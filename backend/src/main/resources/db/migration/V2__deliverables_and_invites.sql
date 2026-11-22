-- ClientFlow phase 2: deliverables, approvals, dependencies, invite links.
-- Functions use fully qualified names because the app's search_path is "public".

CREATE TABLE deliverables (
    id          uuid PRIMARY KEY,
    tenant_id   uuid          NOT NULL REFERENCES tenants,
    client_id   uuid          NOT NULL,
    title       varchar(160)  NOT NULL,
    description varchar(2000) NOT NULL DEFAULT '',
    due_date    date,
    status      varchar(20)   NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'IN_PROGRESS', 'SUBMITTED', 'CHANGES_REQUESTED', 'APPROVED')),
    submission  varchar(2000),          -- what the agency delivered
    feedback    varchar(2000),          -- what the client answered
    version     integer       NOT NULL DEFAULT 0,
    created_at  timestamptz   NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, id),
    UNIQUE (tenant_id, client_id, id),
    FOREIGN KEY (tenant_id, client_id) REFERENCES clients (tenant_id, id)
);

CREATE TABLE deliverable_dependencies (
    tenant_id      uuid NOT NULL,
    client_id      uuid NOT NULL,
    deliverable_id uuid NOT NULL,
    depends_on_id  uuid NOT NULL,
    PRIMARY KEY (deliverable_id, depends_on_id),
    CHECK (deliverable_id <> depends_on_id),
    -- Both ends must be the same agency AND the same client.
    FOREIGN KEY (tenant_id, client_id, deliverable_id) REFERENCES deliverables (tenant_id, client_id, id),
    FOREIGN KEY (tenant_id, client_id, depends_on_id)  REFERENCES deliverables (tenant_id, client_id, id)
);
CREATE INDEX dependencies_by_client ON deliverable_dependencies (tenant_id, client_id);

CREATE TABLE deliverable_events (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id      uuid          NOT NULL,
    deliverable_id uuid          NOT NULL,
    version        integer       NOT NULL,
    status         varchar(20)   NOT NULL,
    actor_id       uuid          NOT NULL,
    actor_name     varchar(120)  NOT NULL,
    note           varchar(2000),
    created_at     timestamptz   NOT NULL DEFAULT now(),
    UNIQUE (deliverable_id, version),
    FOREIGN KEY (tenant_id, deliverable_id) REFERENCES deliverables (tenant_id, id),
    FOREIGN KEY (tenant_id, actor_id) REFERENCES users (tenant_id, id)
);
CREATE TRIGGER events_immutable BEFORE UPDATE OR DELETE ON deliverable_events
    FOR EACH ROW EXECUTE FUNCTION reject_change();
CREATE TRIGGER events_no_truncate BEFORE TRUNCATE ON deliverable_events
    FOR EACH STATEMENT EXECUTE FUNCTION reject_change();

-- The state machine, enforced again in the database: a Java bug cannot fake an approval.
CREATE FUNCTION guard_deliverable() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_role  text    := clientflow.current_app_role();
    v_staff boolean := coalesce(v_role IN ('ADMIN', 'MANAGER'), false);
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'DRAFT' OR NEW.version <> 0 OR NEW.submission IS NOT NULL OR NEW.feedback IS NOT NULL THEN
            RAISE EXCEPTION 'a deliverable must start as an empty draft' USING ERRCODE = 'check_violation';
        END IF;
        RETURN NEW;
    END IF;

    IF NEW.version <> OLD.version + 1 THEN
        RAISE EXCEPTION 'version must increase by one' USING ERRCODE = 'check_violation';
    END IF;

    IF OLD.status = 'DRAFT' AND NEW.status = 'IN_PROGRESS' AND v_staff
        AND NEW.submission IS NULL AND NEW.feedback IS NULL THEN
        IF EXISTS (SELECT 1
                   FROM clientflow.deliverable_dependencies d
                   JOIN clientflow.deliverables p ON p.id = d.depends_on_id
                   WHERE d.deliverable_id = NEW.id AND p.status <> 'APPROVED') THEN
            RAISE EXCEPTION 'dependencies are not approved' USING ERRCODE = 'check_violation';
        END IF;
    ELSIF OLD.status IN ('IN_PROGRESS', 'CHANGES_REQUESTED') AND NEW.status = 'SUBMITTED' AND v_staff
        AND length(trim(NEW.submission)) > 0 AND NEW.feedback IS NULL THEN
        NULL;
    ELSIF OLD.status = 'SUBMITTED' AND NEW.status = 'APPROVED' AND v_role = 'CLIENT'
        AND NEW.submission IS NOT DISTINCT FROM OLD.submission THEN
        NULL;
    ELSIF OLD.status = 'SUBMITTED' AND NEW.status = 'CHANGES_REQUESTED' AND v_role = 'CLIENT'
        AND NEW.submission IS NOT DISTINCT FROM OLD.submission AND length(trim(NEW.feedback)) > 0 THEN
        NULL;
    ELSE
        RAISE EXCEPTION 'illegal transition % -> % by %', OLD.status, NEW.status, v_role
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER deliverable_guard BEFORE INSERT OR UPDATE ON deliverables
    FOR EACH ROW EXECUTE FUNCTION guard_deliverable();

-- The app has no INSERT on events. Only this trigger writes them, so they cannot be forged.
CREATE FUNCTION record_deliverable_event() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
BEGIN
    INSERT INTO clientflow.deliverable_events (tenant_id, deliverable_id, version, status, actor_id, actor_name, note)
    SELECT NEW.tenant_id, NEW.id, NEW.version, NEW.status, u.id, u.name,
           CASE NEW.status WHEN 'SUBMITTED' THEN NEW.submission
                           WHEN 'APPROVED' THEN NEW.feedback
                           WHEN 'CHANGES_REQUESTED' THEN NEW.feedback END
    FROM clientflow.users u
    WHERE u.id = clientflow.current_user_id() AND u.tenant_id = NEW.tenant_id AND u.active;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'no valid actor' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER deliverable_event AFTER INSERT OR UPDATE ON deliverables
    FOR EACH ROW EXECUTE FUNCTION record_deliverable_event();

GRANT SELECT, INSERT ON deliverables TO clientflow_app;
-- No UPDATE on title or description: what was approved can never be reworded.
GRANT UPDATE (status, submission, feedback, version) ON deliverables TO clientflow_app;
GRANT SELECT, INSERT, DELETE ON deliverable_dependencies TO clientflow_app;
GRANT SELECT ON deliverable_events TO clientflow_app;

ALTER TABLE deliverables             ENABLE ROW LEVEL SECURITY;
ALTER TABLE deliverable_dependencies ENABLE ROW LEVEL SECURITY;
ALTER TABLE deliverable_events       ENABLE ROW LEVEL SECURITY;

-- "Can I see the client?" is answered by the clients policy from V1, so that rule lives in one place.
CREATE POLICY deliverable_read ON deliverables FOR SELECT TO clientflow_app
    USING (tenant_id = current_tenant()
           AND (current_app_role() IN ('ADMIN', 'MANAGER') OR (current_app_role() = 'CLIENT' AND status <> 'DRAFT'))
           AND EXISTS (SELECT 1 FROM clients c WHERE c.id = client_id));
CREATE POLICY deliverable_create ON deliverables FOR INSERT TO clientflow_app
    WITH CHECK (tenant_id = current_tenant() AND current_app_role() IN ('ADMIN', 'MANAGER')
                AND EXISTS (SELECT 1 FROM clients c WHERE c.id = client_id));
CREATE POLICY deliverable_update ON deliverables FOR UPDATE TO clientflow_app
    USING (tenant_id = current_tenant()
           AND EXISTS (SELECT 1 FROM clients c WHERE c.id = client_id));

CREATE POLICY dependency_read ON deliverable_dependencies FOR SELECT TO clientflow_app
    USING (tenant_id = current_tenant()
           AND EXISTS (SELECT 1 FROM deliverables d WHERE d.id = deliverable_id));
CREATE POLICY dependency_create ON deliverable_dependencies FOR INSERT TO clientflow_app
    WITH CHECK (tenant_id = current_tenant() AND current_app_role() IN ('ADMIN', 'MANAGER')
                AND EXISTS (SELECT 1 FROM deliverables d WHERE d.id = deliverable_id AND d.status = 'DRAFT'));
CREATE POLICY dependency_delete ON deliverable_dependencies FOR DELETE TO clientflow_app
    USING (tenant_id = current_tenant() AND current_app_role() IN ('ADMIN', 'MANAGER')
           AND EXISTS (SELECT 1 FROM deliverables d WHERE d.id = deliverable_id AND d.status = 'DRAFT'));

CREATE POLICY event_read ON deliverable_events FOR SELECT TO clientflow_app
    USING (tenant_id = current_tenant()
           AND EXISTS (SELECT 1 FROM deliverables d WHERE d.id = deliverable_id));


-- Invite links. Only a SHA-256 hash is stored, so a database leak gives no usable link.
CREATE TABLE invites (
    id          uuid PRIMARY KEY,
    tenant_id   uuid         NOT NULL REFERENCES tenants,
    email       varchar(254) NOT NULL CHECK (email = lower(email)),
    name        varchar(120) NOT NULL,
    role        varchar(20)  NOT NULL CHECK (role IN ('ADMIN', 'MANAGER', 'CLIENT')),
    client_id   uuid,
    token_hash  char(64)     NOT NULL UNIQUE,
    created_by  uuid         NOT NULL,
    expires_at  timestamptz  NOT NULL,
    accepted_at timestamptz,
    revoked_at  timestamptz,
    CHECK ((role = 'CLIENT') = (client_id IS NOT NULL)),
    FOREIGN KEY (tenant_id, client_id) REFERENCES clients (tenant_id, id),
    FOREIGN KEY (tenant_id, created_by) REFERENCES users (tenant_id, id)
);
CREATE UNIQUE INDEX one_open_invite ON invites (tenant_id, email)
    WHERE accepted_at IS NULL AND revoked_at IS NULL;

GRANT SELECT (id, tenant_id, email, name, role, client_id, created_by, expires_at, accepted_at, revoked_at)
    ON invites TO clientflow_app;
GRANT INSERT ON invites TO clientflow_app;
GRANT UPDATE (revoked_at) ON invites TO clientflow_app;

ALTER TABLE invites ENABLE ROW LEVEL SECURITY;
CREATE POLICY invite_read ON invites FOR SELECT TO clientflow_app
    USING (tenant_id = current_tenant() AND current_app_role() = 'ADMIN');
CREATE POLICY invite_create ON invites FOR INSERT TO clientflow_app
    WITH CHECK (tenant_id = current_tenant() AND current_app_role() = 'ADMIN' AND created_by = current_user_id());
CREATE POLICY invite_revoke ON invites FOR UPDATE TO clientflow_app
    USING (tenant_id = current_tenant() AND current_app_role() = 'ADMIN');

-- The invitee has no account, so no tenant scope. These two functions are the only way in.
CREATE FUNCTION invite_preview(p_hash text)
    RETURNS TABLE (o_email text, o_name text, o_role text, o_agency text, o_workspace text)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
    SELECT i.email::text, i.name::text, i.role::text, t.name::text, t.slug::text
    FROM clientflow.invites i
    JOIN clientflow.tenants t ON t.id = i.tenant_id
    JOIN clientflow.users   u ON u.id = i.created_by AND u.active
    WHERE i.token_hash = p_hash AND i.accepted_at IS NULL AND i.revoked_at IS NULL AND i.expires_at > now()
$$;

-- One UPDATE claims the invite. When two requests race, the second matches no row.
CREATE FUNCTION accept_invite(p_hash text, p_user uuid, p_password_hash text) RETURNS uuid
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
    v_invite clientflow.invites;
BEGIN
    UPDATE clientflow.invites i SET accepted_at = now()
    FROM clientflow.users u
    WHERE i.token_hash = p_hash AND i.accepted_at IS NULL AND i.revoked_at IS NULL AND i.expires_at > now()
      AND u.id = i.created_by AND u.active
    RETURNING i.* INTO v_invite;
    IF NOT FOUND THEN
        RETURN NULL;
    END IF;
    INSERT INTO clientflow.users (id, tenant_id, email, password_hash, name, role, client_id)
    VALUES (p_user, v_invite.tenant_id, v_invite.email, p_password_hash, v_invite.name, v_invite.role, v_invite.client_id);
    INSERT INTO clientflow.audit_logs (tenant_id, actor_id, action, target_id, detail)
    VALUES (v_invite.tenant_id, p_user, 'INVITE_ACCEPTED', v_invite.id, v_invite.name || ' as ' || v_invite.role);
    RETURN v_invite.tenant_id;
END $$;

REVOKE ALL ON FUNCTION invite_preview(text) FROM PUBLIC;
REVOKE ALL ON FUNCTION accept_invite(text, uuid, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION invite_preview(text) TO clientflow_app;
GRANT EXECUTE ON FUNCTION accept_invite(text, uuid, text) TO clientflow_app;

-- Admins can no longer create accounts or know someone's password: the app may only insert the
-- first admin while registering an agency. Everyone else arrives through accept_invite.
DROP POLICY user_create ON users;
CREATE POLICY user_create ON users FOR INSERT TO clientflow_app
    WITH CHECK (tenant_id = current_tenant() AND id = current_user_id()
                AND role = 'ADMIN' AND current_app_role() = 'ADMIN');

-- ClientFlow phase 1. Two isolation levels, both enforced by Postgres:
--   1. agency -> agency   (tenant_id)
--   2. client -> client   (inside one agency)
-- Flyway runs as the owner. The app runs as clientflow_app, which cannot bypass RLS.
-- The private schema also keeps these tables out of Supabase's public Data API.

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'clientflow_app') THEN
        CREATE ROLE clientflow_app LOGIN NOBYPASSRLS NOCREATEDB NOCREATEROLE PASSWORD '${appPassword}';
    END IF;
END $$;

GRANT USAGE ON SCHEMA clientflow TO clientflow_app;

-- Who is asking? Set by Spring at the start of every transaction. Missing = NULL = no rows.
CREATE FUNCTION current_tenant() RETURNS uuid LANGUAGE sql STABLE
    AS $$ SELECT nullif(current_setting('app.tenant_id', true), '')::uuid $$;
CREATE FUNCTION current_user_id() RETURNS uuid LANGUAGE sql STABLE
    AS $$ SELECT nullif(current_setting('app.user_id', true), '')::uuid $$;
CREATE FUNCTION current_client() RETURNS uuid LANGUAGE sql STABLE
    AS $$ SELECT nullif(current_setting('app.client_id', true), '')::uuid $$;
CREATE FUNCTION current_app_role() RETURNS text LANGUAGE sql STABLE
    AS $$ SELECT nullif(current_setting('app.role', true), '') $$;

CREATE TABLE tenants (
    id         uuid PRIMARY KEY,
    slug       varchar(40)  NOT NULL UNIQUE,
    name       varchar(120) NOT NULL,
    state_code char(2)      NOT NULL,
    created_at timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE users (
    id            uuid PRIMARY KEY,
    tenant_id     uuid         NOT NULL REFERENCES tenants,
    email         varchar(254) NOT NULL CHECK (email = lower(email)),
    password_hash varchar(100) NOT NULL,
    name          varchar(120) NOT NULL,
    role          varchar(20)  NOT NULL CHECK (role IN ('ADMIN', 'MANAGER', 'CLIENT')),
    client_id     uuid,
    active        boolean      NOT NULL DEFAULT true,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, email),
    UNIQUE (tenant_id, id),
    CHECK ((role = 'CLIENT') = (client_id IS NOT NULL))
);

CREATE TABLE clients (
    id         uuid PRIMARY KEY,
    tenant_id  uuid         NOT NULL REFERENCES tenants,
    name       varchar(120) NOT NULL,
    state_code char(2)      NOT NULL,
    manager_id uuid,
    created_at timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, id),
    UNIQUE (tenant_id, name),
    -- Composite keys: a row can never point at another agency's row.
    FOREIGN KEY (tenant_id, manager_id) REFERENCES users (tenant_id, id)
);

ALTER TABLE users ADD FOREIGN KEY (tenant_id, client_id) REFERENCES clients (tenant_id, id);
CREATE INDEX clients_by_manager ON clients (tenant_id, manager_id);
CREATE INDEX users_by_client ON users (tenant_id, client_id);

CREATE TABLE audit_logs (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id  uuid        NOT NULL REFERENCES tenants,
    actor_id   uuid        NOT NULL,
    action     varchar(60) NOT NULL,
    target_id  uuid        NOT NULL,
    detail     text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, actor_id) REFERENCES users (tenant_id, id)
);
CREATE INDEX audit_by_tenant ON audit_logs (tenant_id, id DESC);

CREATE FUNCTION reject_change() RETURNS trigger LANGUAGE plpgsql
    AS $$ BEGIN RAISE EXCEPTION '% is append-only', TG_TABLE_NAME; END $$;
CREATE TRIGGER audit_immutable BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH ROW EXECUTE FUNCTION reject_change();
CREATE TRIGGER audit_no_truncate BEFORE TRUNCATE ON audit_logs
    FOR EACH STATEMENT EXECUTE FUNCTION reject_change();

-- Login knows only the workspace name. This reveals an id and nothing else.
CREATE FUNCTION tenant_id_for_slug(p_slug text) RETURNS uuid
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = ''
    AS $$ SELECT id FROM clientflow.tenants WHERE slug = p_slug $$;
REVOKE ALL ON FUNCTION tenant_id_for_slug(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION tenant_id_for_slug(text) TO clientflow_app;

GRANT SELECT, INSERT ON tenants, audit_logs TO clientflow_app;
GRANT SELECT, INSERT ON users TO clientflow_app;
GRANT UPDATE (active) ON users TO clientflow_app;
GRANT SELECT, INSERT, DELETE ON clients TO clientflow_app;
GRANT UPDATE (name, state_code, manager_id) ON clients TO clientflow_app;

ALTER TABLE tenants    ENABLE ROW LEVEL SECURITY;
ALTER TABLE users      ENABLE ROW LEVEL SECURITY;
ALTER TABLE clients    ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_logs ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_read ON tenants FOR SELECT TO clientflow_app
    USING (id = current_tenant());
CREATE POLICY tenant_create ON tenants FOR INSERT TO clientflow_app
    WITH CHECK (id = current_tenant() AND current_app_role() = 'ADMIN');

-- AUTH exists only inside login and session checks, already limited to one agency.
CREATE POLICY user_read ON users FOR SELECT TO clientflow_app
    USING (tenant_id = current_tenant()
           AND (current_app_role() IN ('ADMIN', 'AUTH') OR id = current_user_id()));
CREATE POLICY user_create ON users FOR INSERT TO clientflow_app
    WITH CHECK (tenant_id = current_tenant() AND current_app_role() = 'ADMIN');
CREATE POLICY user_update ON users FOR UPDATE TO clientflow_app
    USING (tenant_id = current_tenant() AND current_app_role() = 'ADMIN');

CREATE POLICY client_read ON clients FOR SELECT TO clientflow_app
    USING (tenant_id = current_tenant()
           AND (current_app_role() = 'ADMIN'
                OR (current_app_role() = 'MANAGER' AND manager_id = current_user_id())
                OR (current_app_role() = 'CLIENT'  AND id = current_client())));
CREATE POLICY client_create ON clients FOR INSERT TO clientflow_app
    WITH CHECK (tenant_id = current_tenant() AND current_app_role() = 'ADMIN');
CREATE POLICY client_update ON clients FOR UPDATE TO clientflow_app
    USING (tenant_id = current_tenant() AND current_app_role() = 'ADMIN');
CREATE POLICY client_delete ON clients FOR DELETE TO clientflow_app
    USING (tenant_id = current_tenant() AND current_app_role() = 'ADMIN');

CREATE POLICY audit_read ON audit_logs FOR SELECT TO clientflow_app
    USING (tenant_id = current_tenant() AND current_app_role() = 'ADMIN');
CREATE POLICY audit_create ON audit_logs FOR INSERT TO clientflow_app
    WITH CHECK (tenant_id = current_tenant() AND actor_id = current_user_id());

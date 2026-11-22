-- Phase 3: invoices, monthly plans, payment status. Plain tables and simple rules.
-- Money is stored in paise as whole numbers: Rs 100.50 = 10050.

CREATE TABLE invoice_counters (
    tenant_id   uuid PRIMARY KEY REFERENCES tenants,
    last_number integer NOT NULL
);

CREATE TABLE recurring_plans (
    id           uuid PRIMARY KEY,
    tenant_id    uuid         NOT NULL REFERENCES tenants,
    client_id    uuid         NOT NULL,
    description  varchar(160) NOT NULL,
    amount_paise bigint       NOT NULL CHECK (amount_paise > 0),
    gst_rate     integer      NOT NULL,
    next_date    date         NOT NULL,
    active       boolean      NOT NULL DEFAULT true,
    UNIQUE (tenant_id, id),
    FOREIGN KEY (tenant_id, client_id) REFERENCES clients (tenant_id, id)
);

CREATE TABLE invoices (
    id              uuid PRIMARY KEY,
    tenant_id       uuid         NOT NULL REFERENCES tenants,
    client_id       uuid         NOT NULL,
    number          integer      NOT NULL,
    description     varchar(160) NOT NULL,
    invoice_date    date         NOT NULL,
    amount_paise    bigint       NOT NULL CHECK (amount_paise > 0),
    gst_rate        integer      NOT NULL,
    cgst_paise      bigint       NOT NULL,
    sgst_paise      bigint       NOT NULL,
    igst_paise      bigint       NOT NULL,
    total_paise     bigint       NOT NULL,
    status          varchar(10)  NOT NULL DEFAULT 'UNPAID' CHECK (status IN ('UNPAID', 'PAID')),
    deliverable_id  uuid,
    plan_id         uuid,
    payment_link_id varchar(60),
    payment_url     varchar(300),
    payment_id      varchar(60),
    paid_at         timestamptz,
    UNIQUE (tenant_id, number),
    UNIQUE (deliverable_id),          -- one invoice per deliverable
    UNIQUE (plan_id, invoice_date),   -- one invoice per plan per month
    FOREIGN KEY (tenant_id, client_id) REFERENCES clients (tenant_id, id),
    FOREIGN KEY (tenant_id, client_id, deliverable_id) REFERENCES deliverables (tenant_id, client_id, id),
    FOREIGN KEY (tenant_id, plan_id) REFERENCES recurring_plans (tenant_id, id)
);

GRANT SELECT, INSERT, UPDATE ON invoice_counters TO clientflow_app;
GRANT SELECT, INSERT ON recurring_plans, invoices TO clientflow_app;
GRANT UPDATE (next_date, active) ON recurring_plans TO clientflow_app;
-- The amount and tax of an invoice can never be updated. Only its payment fields can.
GRANT UPDATE (status, payment_link_id, payment_url, payment_id, paid_at) ON invoices TO clientflow_app;

ALTER TABLE invoice_counters ENABLE ROW LEVEL SECURITY;
ALTER TABLE recurring_plans  ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoices         ENABLE ROW LEVEL SECURITY;

-- SYSTEM = our own code with no logged-in user (monthly job, payment webhook). Still one agency at a time.
CREATE POLICY client_system_read ON clients FOR SELECT TO clientflow_app
    USING (tenant_id = current_tenant() AND current_app_role() = 'SYSTEM');

-- The same rule as before: my agency, and a client I am allowed to see.
CREATE POLICY counter_rule ON invoice_counters TO clientflow_app
    USING (tenant_id = current_tenant());
CREATE POLICY invoice_rule ON invoices TO clientflow_app
    USING (tenant_id = current_tenant() AND EXISTS (SELECT 1 FROM clients c WHERE c.id = client_id));
CREATE POLICY plan_rule ON recurring_plans TO clientflow_app
    USING (tenant_id = current_tenant() AND EXISTS (SELECT 1 FROM clients c WHERE c.id = client_id));

-- The daily job must find due plans of every agency. It may only read them.
CREATE POLICY plan_scheduler_read ON recurring_plans FOR SELECT TO clientflow_app
    USING (current_app_role() = 'SCHEDULER');

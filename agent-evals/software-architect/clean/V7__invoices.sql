CREATE TABLE invoices (
    id            UUID PRIMARY KEY,
    tenant_id     UUID NOT NULL REFERENCES tenants(id),
    member_id     UUID NOT NULL REFERENCES members(id),
    issued_at     TIMESTAMPTZ NOT NULL,
    amount_minor  BIGINT NOT NULL,
    currency      CHAR(3) NOT NULL,
    status        VARCHAR(20) NOT NULL,
    version       BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX invoices_tenant_member ON invoices (tenant_id, member_id);
ALTER TABLE invoices ENABLE ROW LEVEL SECURITY;
CREATE POLICY invoices_tenant ON invoices USING (tenant_id = current_setting('kawan.tenant_id')::uuid);

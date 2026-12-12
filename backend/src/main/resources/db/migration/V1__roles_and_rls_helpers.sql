-- Database roles and the row-level-security helper used by every module.
--
-- kawan_app       role of all tenant-scoped work (TenantTx: SET LOCAL ROLE kawan_app + app.tenant_id).
--                 Sees only rows of the tenant in app.tenant_id. May only INSERT and SELECT audit_log.
-- kawan_platform  role of the few cross-tenant operations (PlatformTx): login by email, bootstrap, tenant
--                 creation, public token lookups, incident report, listing tenants for jobs.
-- kawan_retention role of the audit retention job; the only role that may DELETE from audit_log.
--
-- Role creation is idempotent because several application contexts (and environments) share one server.

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'kawan_app') THEN
        CREATE ROLE kawan_app NOLOGIN;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'kawan_platform') THEN
        CREATE ROLE kawan_platform NOLOGIN;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'kawan_retention') THEN
        CREATE ROLE kawan_retention NOLOGIN;
    END IF;
END
$$;

-- The connecting (migrating) user must be allowed to SET ROLE to the three roles. A superuser already is.
DO $$
BEGIN
    IF NOT (SELECT rolsuper FROM pg_roles WHERE rolname = current_user) THEN
        EXECUTE format('GRANT kawan_app, kawan_platform, kawan_retention TO %I', current_user);
    END IF;
END
$$;

GRANT USAGE ON SCHEMA public TO kawan_app, kawan_platform, kawan_retention;

-- Every table and sequence created later by the migrating user (all modules) is usable by the application roles.
-- RLS policies (below) decide which rows they see. audit_log revokes UPDATE and DELETE explicitly.
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO kawan_app, kawan_platform;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO kawan_app, kawan_platform;

-- The tenant of the current transaction, or NULL when none is set. A transaction-local setting reverts to ''
-- (not NULL) on a pooled connection, hence nullif.
CREATE OR REPLACE FUNCTION kawan_current_tenant() RETURNS uuid
    LANGUAGE sql STABLE
AS $$ SELECT nullif(current_setting('app.tenant_id', true), '')::uuid $$;

-- Enables and forces row-level security on a tenant-owned table (one with a tenant_id column):
--   kawan_app sees and writes only rows of the current tenant; kawan_platform sees everything.
-- Every module migration calls it for each tenant-owned table:  SELECT kawan_enable_tenant_rls('my_table');
CREATE OR REPLACE FUNCTION kawan_enable_tenant_rls(tbl regclass) RETURNS void
    LANGUAGE plpgsql
AS $$
BEGIN
    EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', tbl);
    EXECUTE format('ALTER TABLE %s FORCE ROW LEVEL SECURITY', tbl);
    EXECUTE format('DROP POLICY IF EXISTS tenant_isolation ON %s', tbl);
    EXECUTE format('CREATE POLICY tenant_isolation ON %s TO kawan_app '
                   'USING (tenant_id = kawan_current_tenant()) WITH CHECK (tenant_id = kawan_current_tenant())', tbl);
    EXECUTE format('DROP POLICY IF EXISTS platform_access ON %s', tbl);
    EXECUTE format('CREATE POLICY platform_access ON %s TO kawan_platform USING (true) WITH CHECK (true)', tbl);
END
$$;

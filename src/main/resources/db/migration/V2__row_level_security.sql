-- Tenant isolation enforced by PostgreSQL itself.
--
-- The application sets `app.tenant_id` on every connection it borrows from the
-- pool (see TenantAwareDataSource). These policies then hide every row whose
-- tenant_id differs, and reject inserts/updates that would write another
-- tenant's id. If the setting is missing or empty, app_current_tenant() is NULL,
-- `tenant_id = NULL` is never true, and the query sees zero rows (fail closed).

CREATE FUNCTION app_current_tenant() RETURNS uuid
    LANGUAGE sql STABLE
AS $$
    SELECT NULLIF(current_setting('app.tenant_id', true), '')::uuid
$$;

DO $$
DECLARE
    t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['users', 'workflows', 'workflow_steps', 'approval_requests',
                             'request_steps', 'audit_events', 'idempotency_keys']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        -- FORCE applies the policy to the table owner too, so the policy still
        -- holds if someone points the app at the owner account by mistake.
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format(
            'CREATE POLICY tenant_isolation ON %I
                 USING (tenant_id = app_current_tenant())
                 WITH CHECK (tenant_id = app_current_tenant())', t);
    END LOOP;
END
$$;

-- tenants has no RLS on purpose: login has to resolve a tenant slug to an id
-- before any tenant is known. It only holds id, name and slug.

-- Audit history is append-only: no UPDATE or DELETE, for anyone.
CREATE FUNCTION reject_audit_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'audit_events is append-only (% not allowed)', TG_OP
        USING ERRCODE = 'insufficient_privilege';
END
$$;

CREATE TRIGGER audit_events_append_only
    BEFORE UPDATE OR DELETE ON audit_events
    FOR EACH ROW EXECUTE FUNCTION reject_audit_change();

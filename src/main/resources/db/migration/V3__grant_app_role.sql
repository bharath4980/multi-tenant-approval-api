-- The application connects as a separate, non-owner role (${app_role}) that has
-- no BYPASSRLS and no superuser rights, so the RLS policies always apply to it.
-- The role itself is created by infrastructure (docker/postgres/init and the
-- Testcontainers init script), not here, so no password lives in a migration.

GRANT USAGE ON SCHEMA public TO ${app_role};

GRANT SELECT, INSERT ON tenants TO ${app_role};
GRANT SELECT, INSERT, UPDATE ON users, workflows, workflow_steps, approval_requests, request_steps, idempotency_keys
    TO ${app_role};

-- Audit: insert and read only.
GRANT SELECT, INSERT ON audit_events TO ${app_role};

GRANT EXECUTE ON FUNCTION app_current_tenant() TO ${app_role};

-- Runs before every Flyway migrate, as the schema owner.
-- Creates the application's login role if the platform did not create it already.
-- Locally and in tests the role comes from an init script, so this is a no-op there.
-- On a hosted database (e.g. Neon) this lets the app bootstrap its own limited role:
-- not the table owner, no superuser, no BYPASSRLS, so row-level security applies to it.
-- The password comes from the DB_APP_PASSWORD environment variable, never from this file.
-- It must not contain a single quote (Render's generated values are base64, so they never do).
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '${app_role}') THEN
        EXECUTE format('CREATE ROLE %I LOGIN PASSWORD %L NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE',
                       '${app_role}', '${app_password}');
        EXECUTE format('GRANT CONNECT ON DATABASE %I TO %I', current_database(), '${app_role}');
    END IF;
END
$$;

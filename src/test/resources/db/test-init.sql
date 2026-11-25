-- Same shape as docker/postgres/init: a login role with no superuser / BYPASSRLS.
CREATE ROLE approvals_app LOGIN PASSWORD 'app_test' NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;

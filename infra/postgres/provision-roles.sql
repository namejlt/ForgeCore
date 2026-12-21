-- Run as PostgreSQL cluster administrator before deploying ForgeCore.
-- Passwords must come from Secret Manager / deployment secret values, not Git.
CREATE ROLE forgecore_migrator LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOBYPASSRLS;
CREATE ROLE forgecore_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOBYPASSRLS;
CREATE ROLE forgecore_bootstrap LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOBYPASSRLS;

GRANT CREATE, USAGE ON DATABASE forgecore TO forgecore_migrator;
GRANT USAGE ON SCHEMA forgecore TO forgecore_app, forgecore_bootstrap;

-- Apply with the migrator after Flyway migrations:
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA forgecore TO forgecore_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA forgecore TO forgecore_app;
GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA forgecore TO forgecore_app;
REVOKE INSERT, UPDATE, DELETE ON forgecore.fc_permission FROM forgecore_app;
REVOKE UPDATE, DELETE ON forgecore.fc_audit_event, forgecore.fc_requirement_version, forgecore.fc_artifact FROM forgecore_app;
REVOKE ALL ON forgecore.fc_organization_directory, forgecore.fc_gitlab_project_directory FROM forgecore_app;
GRANT SELECT ON forgecore.fc_organization_directory, forgecore.fc_gitlab_project_directory TO forgecore_app;
REVOKE UPDATE, DELETE ON forgecore.fc_credential_binding, forgecore.fc_refresh_token FROM forgecore_bootstrap;
REVOKE ALL ON forgecore.fc_local_credential FROM forgecore_bootstrap;
GRANT SELECT, INSERT, UPDATE ON forgecore.fc_organization, forgecore.fc_user, forgecore.fc_role, forgecore.fc_user_role, forgecore.fc_local_credential TO forgecore_bootstrap;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA forgecore TO forgecore_bootstrap;

-- Verify app role is not owner/superuser/bypassrls and has row_security enabled.
ALTER ROLE forgecore_app SET row_security = on;
ALTER ROLE forgecore_bootstrap SET row_security = on;

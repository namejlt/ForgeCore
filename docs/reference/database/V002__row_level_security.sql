-- ForgeCore V002 tenant / organization isolation (defense in depth)
-- Application connection MUST execute SET LOCAL forgecore.org_id = '<uuid>'
-- inside every transaction before reading or mutating organization-scoped rows.
-- The application DB role must NOT own these tables and must not be SUPERUSER/BYPASSRLS.

SET search_path TO forgecore, public;

CREATE OR REPLACE FUNCTION forgecore.current_org_id()
RETURNS uuid
LANGUAGE sql STABLE AS $$
    SELECT nullif(current_setting('forgecore.org_id', true), '')::uuid
$$;

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY[
      'fc_department','fc_user','fc_user_department','fc_role',
      'fc_role_permission','fc_user_role','fc_project','fc_project_member','fc_repository',
      'fc_project_repository','fc_model_provider','fc_model_config','fc_agent_definition',
      'fc_agent_version','fc_tool_definition','fc_workflow_definition','fc_workflow_version',
      'fc_workflow_node','fc_workflow_edge','fc_requirement','fc_requirement_version',
      'fc_development_task','fc_task_dependency','fc_artifact','fc_workflow_run',
      'fc_node_execution','fc_execution_attempt','fc_approval','fc_quality_rule',
      'fc_quality_check','fc_test_case','fc_test_execution','fc_deployment_environment',
      'fc_delivery','fc_knowledge_document','fc_knowledge_chunk','fc_model_usage',
      'fc_audit_event','fc_outbox_event','fc_idempotency_record','fc_notification'
    ] LOOP
      EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
      EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
      EXECUTE format('DROP POLICY IF EXISTS org_isolation ON %I', t);
      EXECUTE format(
        'CREATE POLICY org_isolation ON %I USING (organization_id = forgecore.current_org_id()) WITH CHECK (organization_id = forgecore.current_org_id())',
        t
      );
    END LOOP;
END $$;

ALTER TABLE fc_organization ENABLE ROW LEVEL SECURITY;
ALTER TABLE fc_organization FORCE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS org_isolation ON fc_organization;
CREATE POLICY org_isolation ON fc_organization
  USING (id = forgecore.current_org_id())
  WITH CHECK (id = forgecore.current_org_id());

-- Permission catalog is global and intentionally not protected by organization RLS.
-- Provide only SELECT to the application runtime role.
-- Example provisioning sequence (run as schema owner; replace role names):
-- GRANT USAGE ON SCHEMA forgecore TO forgecore_app;
-- GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA forgecore TO forgecore_app;
-- REVOKE INSERT, UPDATE, DELETE ON fc_permission FROM forgecore_app;
-- REVOKE UPDATE, DELETE ON fc_audit_event, fc_requirement_version, fc_artifact FROM forgecore_app;
-- GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA forgecore TO forgecore_app;
-- ALTER DEFAULT PRIVILEGES IN SCHEMA forgecore GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO forgecore_app;
-- Re-apply the REVOKE statements after any migration that creates a new append-only table.
-- Use a separate read-only role for analytics and a separate migration role as table owner.

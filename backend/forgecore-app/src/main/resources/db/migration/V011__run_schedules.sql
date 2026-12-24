-- ForgeCore V011: durable cron schedules for workflow runs
CREATE TABLE forgecore.fc_run_schedule (
    id                      uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id         uuid NOT NULL REFERENCES forgecore.fc_organization(id) ON DELETE CASCADE,
    project_id              uuid NOT NULL REFERENCES forgecore.fc_project(id) ON DELETE CASCADE,
    workflow_version_id     uuid NOT NULL REFERENCES forgecore.fc_workflow_version(id) ON DELETE CASCADE,
    requirement_id          uuid REFERENCES forgecore.fc_requirement(id) ON DELETE SET NULL,
    name                    varchar(200) NOT NULL,
    cron_expression         varchar(120) NOT NULL,
    timezone                varchar(64) NOT NULL DEFAULT 'Asia/Shanghai',
    input_snapshot          jsonb NOT NULL DEFAULT '{}'::jsonb,
    selected_repositories   jsonb NOT NULL DEFAULT '[]'::jsonb,
    enabled                 boolean NOT NULL DEFAULT true,
    next_run_at             timestamptz NOT NULL,
    last_run_at             timestamptz,
    last_run_id             uuid REFERENCES forgecore.fc_workflow_run(id) ON DELETE SET NULL,
    created_by              uuid REFERENCES forgecore.fc_user(id),
    created_at              timestamptz NOT NULL DEFAULT now(),
    updated_at              timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_fc_run_schedule_due ON forgecore.fc_run_schedule(enabled, next_run_at);
CREATE INDEX idx_fc_run_schedule_project ON forgecore.fc_run_schedule(organization_id, project_id, created_at DESC);
CREATE TRIGGER trg_fc_run_schedule_updated_at
    BEFORE UPDATE ON forgecore.fc_run_schedule
    FOR EACH ROW EXECUTE FUNCTION forgecore.set_updated_at();
ALTER TABLE forgecore.fc_run_schedule ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_run_schedule FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_run_schedule
    USING (organization_id = forgecore.current_org_id())
    WITH CHECK (organization_id = forgecore.current_org_id());

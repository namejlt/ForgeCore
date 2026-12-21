-- ForgeCore V005: GitLab directory/webhooks, quality waivers, deployments and independent reviews
CREATE TABLE forgecore.fc_gitlab_project_directory (
    gitlab_instance_url varchar(500) NOT NULL,
    gitlab_project_id bigint NOT NULL,
    organization_id uuid NOT NULL REFERENCES forgecore.fc_organization(id) ON DELETE CASCADE,
    repository_id uuid NOT NULL REFERENCES forgecore.fc_repository(id) ON DELETE CASCADE,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (gitlab_instance_url, gitlab_project_id)
);
CREATE OR REPLACE FUNCTION forgecore.sync_gitlab_project_directory()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = forgecore, pg_catalog AS $$
BEGIN
  INSERT INTO fc_gitlab_project_directory(gitlab_instance_url, gitlab_project_id, organization_id, repository_id, updated_at)
  VALUES (NEW.gitlab_instance_url, NEW.gitlab_project_id, NEW.organization_id, NEW.id, now())
  ON CONFLICT (gitlab_instance_url, gitlab_project_id) DO UPDATE SET organization_id = EXCLUDED.organization_id, repository_id = EXCLUDED.repository_id, updated_at = now();
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_fc_repository_gitlab_directory AFTER INSERT OR UPDATE OF gitlab_instance_url, gitlab_project_id ON forgecore.fc_repository
FOR EACH ROW EXECUTE FUNCTION forgecore.sync_gitlab_project_directory();
INSERT INTO forgecore.fc_gitlab_project_directory(gitlab_instance_url, gitlab_project_id, organization_id, repository_id)
SELECT gitlab_instance_url, gitlab_project_id, organization_id, id FROM forgecore.fc_repository
ON CONFLICT (gitlab_instance_url, gitlab_project_id) DO NOTHING;

CREATE TABLE forgecore.fc_gitlab_webhook_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES forgecore.fc_organization(id) ON DELETE CASCADE,
    gitlab_project_id bigint NOT NULL,
    event_uuid varchar(128) NOT NULL,
    event_type varchar(80) NOT NULL,
    payload jsonb NOT NULL DEFAULT '{}'::jsonb,
    status varchar(20) NOT NULL DEFAULT 'received' CHECK (status IN ('received','processed','failed')),
    error_message text,
    received_at timestamptz NOT NULL DEFAULT now(),
    processed_at timestamptz,
    UNIQUE (organization_id, event_uuid)
);
CREATE INDEX idx_fc_gitlab_webhook_status ON forgecore.fc_gitlab_webhook_event(organization_id, status, received_at);

CREATE TABLE forgecore.fc_quality_waiver (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES forgecore.fc_organization(id),
    project_id uuid NOT NULL REFERENCES forgecore.fc_project(id),
    quality_check_id uuid NOT NULL REFERENCES forgecore.fc_quality_check(id) ON DELETE CASCADE,
    reason text NOT NULL,
    approved_by uuid NOT NULL REFERENCES forgecore.fc_user(id),
    valid_until timestamptz NOT NULL,
    revoked_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (valid_until > created_at)
);
CREATE INDEX idx_fc_quality_waiver_check ON forgecore.fc_quality_waiver(organization_id, quality_check_id, valid_until);

CREATE TABLE forgecore.fc_deployment_record (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES forgecore.fc_organization(id),
    project_id uuid NOT NULL REFERENCES forgecore.fc_project(id),
    delivery_id uuid NOT NULL REFERENCES forgecore.fc_delivery(id) ON DELETE CASCADE,
    environment_id uuid NOT NULL REFERENCES forgecore.fc_deployment_environment(id),
    status varchar(30) NOT NULL DEFAULT 'requested' CHECK (status IN ('requested','running','succeeded','failed','rolled_back','cancelled')),
    external_id varchar(255),
    release_version varchar(200),
    rollback_of uuid REFERENCES forgecore.fc_deployment_record(id),
    details jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_by uuid REFERENCES forgecore.fc_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    completed_at timestamptz
);
CREATE INDEX idx_fc_deployment_record_delivery ON forgecore.fc_deployment_record(organization_id, delivery_id, created_at DESC);
CREATE INDEX idx_fc_deployment_record_environment ON forgecore.fc_deployment_record(organization_id, environment_id, status);

CREATE TABLE forgecore.fc_code_review (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES forgecore.fc_organization(id),
    project_id uuid NOT NULL REFERENCES forgecore.fc_project(id),
    run_id uuid REFERENCES forgecore.fc_workflow_run(id) ON DELETE CASCADE,
    task_id uuid REFERENCES forgecore.fc_development_task(id) ON DELETE CASCADE,
    delivery_id uuid REFERENCES forgecore.fc_delivery(id) ON DELETE CASCADE,
    implementer_user_id uuid REFERENCES forgecore.fc_user(id),
    reviewer_user_id uuid NOT NULL REFERENCES forgecore.fc_user(id),
    status varchar(30) NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','approved','changes_requested','rejected')),
    comment text,
    created_at timestamptz NOT NULL DEFAULT now(),
    reviewed_at timestamptz,
    CHECK (implementer_user_id IS NULL OR implementer_user_id <> reviewer_user_id)
);
CREATE INDEX idx_fc_code_review_project_status ON forgecore.fc_code_review(organization_id, project_id, status, created_at DESC);

ALTER TABLE forgecore.fc_gitlab_webhook_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_gitlab_webhook_event FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_gitlab_webhook_event USING (organization_id = forgecore.current_org_id()) WITH CHECK (organization_id = forgecore.current_org_id());
ALTER TABLE forgecore.fc_quality_waiver ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_quality_waiver FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_quality_waiver USING (organization_id = forgecore.current_org_id()) WITH CHECK (organization_id = forgecore.current_org_id());
ALTER TABLE forgecore.fc_deployment_record ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_deployment_record FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_deployment_record USING (organization_id = forgecore.current_org_id()) WITH CHECK (organization_id = forgecore.current_org_id());
ALTER TABLE forgecore.fc_code_review ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_code_review FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_code_review USING (organization_id = forgecore.current_org_id()) WITH CHECK (organization_id = forgecore.current_org_id());

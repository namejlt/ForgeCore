-- ForgeCore V010: governed workflow template catalog and immutable template versions
CREATE TABLE forgecore.fc_workflow_template (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES forgecore.fc_organization(id) ON DELETE CASCADE,
    project_id      uuid REFERENCES forgecore.fc_project(id) ON DELETE CASCADE,
    template_code   varchar(100) NOT NULL,
    name            varchar(200) NOT NULL,
    category        varchar(40) NOT NULL CHECK (category IN ('product_delivery','feature_iteration','bugfix','refactor','maintenance','custom')),
    description     text,
    scope           varchar(20) NOT NULL DEFAULT 'organization' CHECK (scope IN ('built_in','organization','project')),
    status          varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled','archived')),
    created_by      uuid REFERENCES forgecore.fc_user(id),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, template_code)
);

CREATE TABLE forgecore.fc_workflow_template_version (
    id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  uuid NOT NULL REFERENCES forgecore.fc_organization(id) ON DELETE CASCADE,
    template_id      uuid NOT NULL REFERENCES forgecore.fc_workflow_template(id) ON DELETE CASCADE,
    version_no       integer NOT NULL CHECK (version_no > 0),
    status           varchar(20) NOT NULL DEFAULT 'draft' CHECK (status IN ('draft','published','deprecated')),
    bundle           jsonb NOT NULL DEFAULT '{}'::jsonb,
    parameter_schema jsonb NOT NULL DEFAULT '{}'::jsonb,
    requirements     jsonb NOT NULL DEFAULT '[]'::jsonb,
    checksum         varchar(128) NOT NULL,
    published_by     uuid REFERENCES forgecore.fc_user(id),
    published_at     timestamptz,
    created_by       uuid REFERENCES forgecore.fc_user(id),
    created_at       timestamptz NOT NULL DEFAULT now(),
    UNIQUE (template_id, version_no),
    CHECK ((status <> 'published') OR (published_at IS NOT NULL))
);

CREATE INDEX idx_fc_workflow_template_version_template
    ON forgecore.fc_workflow_template_version(template_id, version_no DESC);
CREATE INDEX idx_fc_workflow_template_version_org_status
    ON forgecore.fc_workflow_template_version(organization_id, status);

CREATE TRIGGER trg_fc_workflow_template_updated_at
    BEFORE UPDATE ON forgecore.fc_workflow_template
    FOR EACH ROW EXECUTE FUNCTION forgecore.set_updated_at();
CREATE TRIGGER trg_fc_workflow_template_version_immutable
    BEFORE UPDATE ON forgecore.fc_workflow_template_version
    FOR EACH ROW EXECUTE FUNCTION forgecore.reject_published_version_mutation();
CREATE TRIGGER trg_fc_workflow_template_version_no_delete
    BEFORE DELETE ON forgecore.fc_workflow_template_version
    FOR EACH ROW EXECUTE FUNCTION forgecore.reject_published_version_delete();

ALTER TABLE forgecore.fc_workflow_template ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_workflow_template FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_workflow_template
    USING (organization_id = forgecore.current_org_id())
    WITH CHECK (organization_id = forgecore.current_org_id());

ALTER TABLE forgecore.fc_workflow_template_version ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_workflow_template_version FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_workflow_template_version
    USING (organization_id = forgecore.current_org_id())
    WITH CHECK (organization_id = forgecore.current_org_id());

-- ForgeCore V007: requirement attachments (metadata only; bytes live in object storage)
CREATE TABLE forgecore.fc_requirement_attachment (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES forgecore.fc_organization(id) ON DELETE CASCADE,
    project_id uuid NOT NULL REFERENCES forgecore.fc_project(id) ON DELETE CASCADE,
    requirement_id uuid NOT NULL REFERENCES forgecore.fc_requirement(id) ON DELETE CASCADE,
    filename varchar(300) NOT NULL,
    content_type varchar(200) NOT NULL,
    storage_uri varchar(1500) NOT NULL,
    file_size_bytes bigint NOT NULL CHECK (file_size_bytes >= 0),
    checksum varchar(128) NOT NULL,
    created_by uuid REFERENCES forgecore.fc_user(id),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_fc_requirement_attachment_requirement ON forgecore.fc_requirement_attachment(organization_id, requirement_id, created_at DESC);
ALTER TABLE forgecore.fc_requirement_attachment ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_requirement_attachment FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_requirement_attachment USING (organization_id = forgecore.current_org_id()) WITH CHECK (organization_id = forgecore.current_org_id());

CREATE TABLE forgecore.fc_annotation (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES forgecore.fc_organization(id) ON DELETE CASCADE,
    project_id uuid NOT NULL REFERENCES forgecore.fc_project(id) ON DELETE CASCADE,
    entity_type varchar(60) NOT NULL,
    entity_id uuid NOT NULL,
    content text NOT NULL,
    anchor jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_by uuid REFERENCES forgecore.fc_user(id),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_fc_annotation_entity ON forgecore.fc_annotation(organization_id, project_id, entity_type, entity_id, created_at DESC);
ALTER TABLE forgecore.fc_annotation ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_annotation FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_annotation USING (organization_id = forgecore.current_org_id()) WITH CHECK (organization_id = forgecore.current_org_id());

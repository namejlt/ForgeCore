-- ForgeCore V008: local Git repositories, conversational task workspace and workflow canvas metadata
ALTER TABLE forgecore.fc_repository DROP CONSTRAINT IF EXISTS fc_repository_provider_check;
ALTER TABLE forgecore.fc_repository
    ADD CONSTRAINT fc_repository_provider_check CHECK (provider IN ('gitlab','local'));
ALTER TABLE forgecore.fc_repository ALTER COLUMN credential_secret_ref DROP NOT NULL;
ALTER TABLE forgecore.fc_repository ADD COLUMN IF NOT EXISTS local_path varchar(1000);
CREATE INDEX IF NOT EXISTS idx_fc_repository_local_path
    ON forgecore.fc_repository(organization_id, local_path) WHERE local_path IS NOT NULL;

CREATE TABLE forgecore.fc_conversation_session (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES forgecore.fc_organization(id) ON DELETE CASCADE,
    project_id uuid NOT NULL REFERENCES forgecore.fc_project(id) ON DELETE CASCADE,
    user_id uuid NOT NULL REFERENCES forgecore.fc_user(id),
    title varchar(300) NOT NULL DEFAULT '�¶Ի�',
    executor_kind varchar(40) NOT NULL DEFAULT 'codex',
    model_code varchar(160),
    cli_session_id varchar(255),
    workspace_path varchar(1500),
    status varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','archived')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_fc_conversation_session_project
    ON forgecore.fc_conversation_session(organization_id, project_id, updated_at DESC);

CREATE TABLE forgecore.fc_conversation_message (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES forgecore.fc_organization(id) ON DELETE CASCADE,
    session_id uuid NOT NULL REFERENCES forgecore.fc_conversation_session(id) ON DELETE CASCADE,
    role varchar(20) NOT NULL CHECK (role IN ('user','assistant','system')),
    content text NOT NULL,
    activity jsonb NOT NULL DEFAULT '{}'::jsonb,
    usage jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_fc_conversation_message_session
    ON forgecore.fc_conversation_message(organization_id, session_id, created_at);

ALTER TABLE forgecore.fc_requirement
    ADD COLUMN IF NOT EXISTS conversation_session_id uuid REFERENCES forgecore.fc_conversation_session(id) ON DELETE SET NULL;
CREATE INDEX IF NOT EXISTS idx_fc_requirement_conversation
    ON forgecore.fc_requirement(organization_id, conversation_session_id)
    WHERE conversation_session_id IS NOT NULL;

CREATE TRIGGER trg_fc_conversation_session_updated_at
    BEFORE UPDATE ON forgecore.fc_conversation_session
    FOR EACH ROW EXECUTE FUNCTION forgecore.set_updated_at();

ALTER TABLE forgecore.fc_conversation_session ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_conversation_session FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_conversation_session
    USING (organization_id = forgecore.current_org_id())
    WITH CHECK (organization_id = forgecore.current_org_id());

ALTER TABLE forgecore.fc_conversation_message ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_conversation_message FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_conversation_message
    USING (organization_id = forgecore.current_org_id())
    WITH CHECK (organization_id = forgecore.current_org_id());

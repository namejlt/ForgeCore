-- ForgeCore V003: local identity, credential bindings, approval actions and CLI metadata
CREATE TABLE forgecore.fc_organization_directory (
    code varchar(64) PRIMARY KEY,
    organization_id uuid NOT NULL UNIQUE REFERENCES forgecore.fc_organization(id) ON DELETE CASCADE,
    status varchar(20) NOT NULL DEFAULT 'active',
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE OR REPLACE FUNCTION forgecore.sync_organization_directory()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = forgecore, pg_catalog AS $$
BEGIN
  INSERT INTO fc_organization_directory(code, organization_id, status, updated_at)
  VALUES (NEW.code, NEW.id, NEW.status, now())
  ON CONFLICT (code) DO UPDATE SET organization_id = EXCLUDED.organization_id, status = EXCLUDED.status, updated_at = now();
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_fc_organization_directory_sync AFTER INSERT OR UPDATE OF code, status ON forgecore.fc_organization
FOR EACH ROW EXECUTE FUNCTION forgecore.sync_organization_directory();
INSERT INTO forgecore.fc_organization_directory(code, organization_id, status)
SELECT code, id, status FROM forgecore.fc_organization ON CONFLICT (code) DO NOTHING;

CREATE TABLE forgecore.fc_local_credential (
    user_id uuid PRIMARY KEY REFERENCES forgecore.fc_user(id) ON DELETE CASCADE,
    organization_id uuid NOT NULL REFERENCES forgecore.fc_organization(id),
    password_hash varchar(255) NOT NULL,
    must_change_password boolean NOT NULL DEFAULT true,
    failed_attempts integer NOT NULL DEFAULT 0 CHECK (failed_attempts >= 0),
    locked_until timestamptz,
    password_changed_at timestamptz NOT NULL DEFAULT now(),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_fc_local_credential_org ON forgecore.fc_local_credential(organization_id);

CREATE TABLE forgecore.fc_refresh_token (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES forgecore.fc_organization(id),
    user_id uuid NOT NULL REFERENCES forgecore.fc_user(id) ON DELETE CASCADE,
    token_hash char(64) NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    replaced_by uuid REFERENCES forgecore.fc_refresh_token(id),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_fc_refresh_token_user ON forgecore.fc_refresh_token(organization_id, user_id, expires_at);

CREATE TABLE forgecore.fc_credential_binding (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES forgecore.fc_organization(id),
    project_id uuid REFERENCES forgecore.fc_project(id) ON DELETE CASCADE,
    user_id uuid REFERENCES forgecore.fc_user(id) ON DELETE CASCADE,
    binding_type varchar(40) NOT NULL CHECK (binding_type IN ('agent_cli','gitlab','model_api','deployment')),
    provider_kind varchar(80) NOT NULL,
    secret_ref varchar(500) NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled','expired')),
    expires_at timestamptz,
    created_by uuid REFERENCES forgecore.fc_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((project_id IS NOT NULL)::int + (user_id IS NOT NULL)::int <= 1)
);
CREATE INDEX idx_fc_credential_binding_scope ON forgecore.fc_credential_binding(organization_id, binding_type, provider_kind, status);

CREATE TRIGGER trg_fc_local_credential_updated_at BEFORE UPDATE ON forgecore.fc_local_credential FOR EACH ROW EXECUTE FUNCTION forgecore.set_updated_at();
CREATE TRIGGER trg_fc_credential_binding_updated_at BEFORE UPDATE ON forgecore.fc_credential_binding FOR EACH ROW EXECUTE FUNCTION forgecore.set_updated_at();

ALTER TABLE forgecore.fc_local_credential ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_local_credential FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_local_credential USING (organization_id = forgecore.current_org_id()) WITH CHECK (organization_id = forgecore.current_org_id());
ALTER TABLE forgecore.fc_refresh_token ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_refresh_token FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_refresh_token USING (organization_id = forgecore.current_org_id()) WITH CHECK (organization_id = forgecore.current_org_id());
ALTER TABLE forgecore.fc_credential_binding ENABLE ROW LEVEL SECURITY;
ALTER TABLE forgecore.fc_credential_binding FORCE ROW LEVEL SECURITY;
CREATE POLICY org_isolation ON forgecore.fc_credential_binding USING (organization_id = forgecore.current_org_id()) WITH CHECK (organization_id = forgecore.current_org_id());

ALTER TABLE forgecore.fc_execution_attempt ADD COLUMN executor_version varchar(120);

ALTER TABLE forgecore.fc_approval DROP CONSTRAINT IF EXISTS fc_approval_status_check;
ALTER TABLE forgecore.fc_approval ADD CONSTRAINT fc_approval_status_check CHECK (status IN ('pending','approved','rejected','changes_requested','information_required','escalated','cancelled','expired'));
ALTER TABLE forgecore.fc_approval DROP CONSTRAINT IF EXISTS fc_approval_decision_check;
ALTER TABLE forgecore.fc_approval ADD CONSTRAINT fc_approval_decision_check CHECK (decision IN ('approve','approve_with_changes','request_changes','provide_information','escalate','reject','cancel'));

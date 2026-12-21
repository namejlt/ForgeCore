-- ForgeCore V001 core schema
-- Target: PostgreSQL 16+ (uses gen_random_uuid())
-- Notes:
-- 1. Secrets are NEVER stored here. Store only secret_ref values into Vault/KMS/secret manager.
-- 2. Temporal's own persistence databases are separate from this application schema.
-- 3. Apply migrations using Flyway/Liquibase, not by editing an already-applied migration.

CREATE SCHEMA IF NOT EXISTS forgecore;
SET search_path TO forgecore, public;

CREATE OR REPLACE FUNCTION forgecore.set_updated_at()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.updated_at = now();
    RETURN NEW;
END;
$$;

-- -----------------------------------------------------------------------------
-- Organization, identity and access control
-- -----------------------------------------------------------------------------
CREATE TABLE fc_organization (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code            varchar(64) NOT NULL UNIQUE,
    name            varchar(200) NOT NULL,
    status          varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','suspended','archived')),
    settings        jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE fc_department (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES fc_organization(id),
    parent_id       uuid REFERENCES fc_department(id),
    code            varchar(64) NOT NULL,
    name            varchar(200) NOT NULL,
    status          varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled')),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, code)
);
CREATE INDEX idx_fc_department_parent ON fc_department(parent_id);

CREATE TABLE fc_user (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES fc_organization(id),
    oidc_issuer     varchar(500),
    oidc_subject    varchar(300),
    username        varchar(120) NOT NULL,
    display_name    varchar(200) NOT NULL,
    email           varchar(320),
    status          varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','locked','disabled')),
    last_login_at   timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, username),
    UNIQUE (oidc_issuer, oidc_subject)
);
CREATE INDEX idx_fc_user_org_status ON fc_user(organization_id, status);
CREATE INDEX idx_fc_user_email ON fc_user(organization_id, email);

CREATE TABLE fc_user_department (
    organization_id uuid NOT NULL REFERENCES fc_organization(id),
    user_id         uuid NOT NULL REFERENCES fc_user(id) ON DELETE CASCADE,
    department_id   uuid NOT NULL REFERENCES fc_department(id) ON DELETE CASCADE,
    is_primary      boolean NOT NULL DEFAULT false,
    created_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, department_id)
);
CREATE INDEX idx_fc_user_department_department ON fc_user_department(department_id);

CREATE TABLE fc_role (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES fc_organization(id),
    role_code       varchar(80) NOT NULL,
    name            varchar(120) NOT NULL,
    description     text,
    is_system       boolean NOT NULL DEFAULT false,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, role_code)
);

-- Permission catalog is platform-wide; organization-specific grants live in fc_role_permission.
CREATE TABLE fc_permission (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    permission_code varchar(120) NOT NULL UNIQUE,
    resource        varchar(80) NOT NULL,
    action          varchar(40) NOT NULL,
    description     text,
    created_at      timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE fc_role_permission (
    organization_id uuid NOT NULL REFERENCES fc_organization(id),
    role_id         uuid NOT NULL REFERENCES fc_role(id) ON DELETE CASCADE,
    permission_id   uuid NOT NULL REFERENCES fc_permission(id) ON DELETE CASCADE,
    created_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (role_id, permission_id)
);

CREATE TABLE fc_user_role (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES fc_organization(id),
    user_id         uuid NOT NULL REFERENCES fc_user(id) ON DELETE CASCADE,
    role_id         uuid NOT NULL REFERENCES fc_role(id) ON DELETE CASCADE,
    project_id      uuid,
    granted_by      uuid REFERENCES fc_user(id),
    expires_at      timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE NULLS NOT DISTINCT (user_id, role_id, project_id)
);
CREATE INDEX idx_fc_user_role_project ON fc_user_role(project_id);

-- -----------------------------------------------------------------------------
-- Projects and GitLab repositories
-- -----------------------------------------------------------------------------
CREATE TABLE fc_project (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    project_key         varchar(64) NOT NULL,
    name                varchar(200) NOT NULL,
    description         text,
    status              varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','paused','archived')),
    default_branch      varchar(200) NOT NULL DEFAULT 'main',
    frontend_stack      jsonb NOT NULL DEFAULT '{}'::jsonb,
    backend_stack       jsonb NOT NULL DEFAULT '{}'::jsonb,
    database_stack      jsonb NOT NULL DEFAULT '{}'::jsonb,
    build_config        jsonb NOT NULL DEFAULT '{}'::jsonb,
    development_rules   text,
    settings            jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_by          uuid REFERENCES fc_user(id),
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    deleted_at          timestamptz,
    UNIQUE (organization_id, project_key)
);
CREATE INDEX idx_fc_project_org_status ON fc_project(organization_id, status) WHERE deleted_at IS NULL;

CREATE TABLE fc_project_member (
    organization_id uuid NOT NULL REFERENCES fc_organization(id),
    project_id      uuid NOT NULL REFERENCES fc_project(id) ON DELETE CASCADE,
    user_id         uuid NOT NULL REFERENCES fc_user(id) ON DELETE CASCADE,
    member_role     varchar(40) NOT NULL DEFAULT 'member' CHECK (member_role IN ('owner','manager','product','developer','tester','operator','viewer')),
    joined_at       timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (project_id, user_id)
);
CREATE INDEX idx_fc_project_member_user ON fc_project_member(user_id, project_id);

CREATE TABLE fc_repository (
    id                      uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id         uuid NOT NULL REFERENCES fc_organization(id),
    provider                varchar(20) NOT NULL DEFAULT 'gitlab' CHECK (provider IN ('gitlab')),
    gitlab_instance_url     varchar(500) NOT NULL,
    gitlab_project_id       bigint NOT NULL,
    namespace_path          varchar(500),
    project_path            varchar(500) NOT NULL,
    clone_url               varchar(1000) NOT NULL,
    web_url                 varchar(1000),
    default_branch          varchar(200) NOT NULL DEFAULT 'main',
    credential_secret_ref   varchar(500) NOT NULL,
    credential_type         varchar(40) NOT NULL DEFAULT 'project_access_token',
    credential_expires_at   timestamptz,
    status                  varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','invalid','disabled')),
    created_by              uuid REFERENCES fc_user(id),
    created_at              timestamptz NOT NULL DEFAULT now(),
    updated_at              timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, gitlab_instance_url, gitlab_project_id)
);
CREATE INDEX idx_fc_repository_org_status ON fc_repository(organization_id, status);

CREATE TABLE fc_project_repository (
    organization_id uuid NOT NULL REFERENCES fc_organization(id),
    project_id      uuid NOT NULL REFERENCES fc_project(id) ON DELETE CASCADE,
    repository_id   uuid NOT NULL REFERENCES fc_repository(id),
    repository_role varchar(30) NOT NULL DEFAULT 'primary' CHECK (repository_role IN ('primary','frontend','backend','shared','infra')),
    is_primary      boolean NOT NULL DEFAULT false,
    created_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (project_id, repository_id)
);
CREATE UNIQUE INDEX uq_fc_project_primary_repo ON fc_project_repository(project_id) WHERE is_primary = true;
CREATE INDEX idx_fc_project_repository_repo ON fc_project_repository(repository_id);

-- -----------------------------------------------------------------------------
-- Model, Agent and tool catalog
-- -----------------------------------------------------------------------------
CREATE TABLE fc_model_provider (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES fc_organization(id),
    provider_code   varchar(80) NOT NULL,
    name            varchar(160) NOT NULL,
    provider_type   varchar(40) NOT NULL CHECK (provider_type IN ('openai_compatible','anthropic','azure_openai','local','custom')),
    base_url        varchar(1000),
    secret_ref      varchar(500),
    status          varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled','degraded')),
    config          jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, provider_code)
);

CREATE TABLE fc_model_config (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    provider_id         uuid NOT NULL REFERENCES fc_model_provider(id),
    model_code          varchar(120) NOT NULL,
    display_name        varchar(200) NOT NULL,
    context_window      integer,
    max_output_tokens   integer,
    capabilities        jsonb NOT NULL DEFAULT '{}'::jsonb,
    pricing             jsonb NOT NULL DEFAULT '{}'::jsonb,
    default_params      jsonb NOT NULL DEFAULT '{}'::jsonb,
    status              varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled','deprecated')),
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (provider_id, model_code)
);
CREATE INDEX idx_fc_model_config_org_status ON fc_model_config(organization_id, status);

CREATE TABLE fc_agent_definition (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES fc_organization(id),
    project_id      uuid REFERENCES fc_project(id),
    agent_code      varchar(100) NOT NULL,
    name            varchar(160) NOT NULL,
    role_type       varchar(60) NOT NULL,
    description     text,
    status          varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled','archived')),
    created_by      uuid REFERENCES fc_user(id),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, agent_code)
);

CREATE TABLE fc_agent_version (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    agent_id            uuid NOT NULL REFERENCES fc_agent_definition(id) ON DELETE CASCADE,
    version_no          integer NOT NULL CHECK (version_no > 0),
    executor_type       varchar(20) NOT NULL CHECK (executor_type IN ('api','cli')),
    model_config_id     uuid REFERENCES fc_model_config(id),
    system_prompt       text NOT NULL,
    input_schema        jsonb NOT NULL DEFAULT '{}'::jsonb,
    output_schema       jsonb NOT NULL DEFAULT '{}'::jsonb,
    tool_allowlist      jsonb NOT NULL DEFAULT '[]'::jsonb,
    knowledge_scope     jsonb NOT NULL DEFAULT '{}'::jsonb,
    execution_config    jsonb NOT NULL DEFAULT '{}'::jsonb,
    budget_config       jsonb NOT NULL DEFAULT '{}'::jsonb,
    checksum            varchar(128) NOT NULL,
    status              varchar(20) NOT NULL DEFAULT 'draft' CHECK (status IN ('draft','published','deprecated')),
    created_by          uuid REFERENCES fc_user(id),
    created_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (agent_id, version_no),
    UNIQUE (agent_id, checksum)
);
CREATE INDEX idx_fc_agent_version_org_status ON fc_agent_version(organization_id, status);

CREATE TABLE fc_tool_definition (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    tool_code           varchar(100) NOT NULL,
    name                varchar(160) NOT NULL,
    tool_type           varchar(40) NOT NULL CHECK (tool_type IN ('git','file','shell','http','browser','database_readonly','mcp','ci','test','artifact')),
    description         text,
    input_schema        jsonb NOT NULL DEFAULT '{}'::jsonb,
    permission_schema   jsonb NOT NULL DEFAULT '{}'::jsonb,
    secret_ref          varchar(500),
    config              jsonb NOT NULL DEFAULT '{}'::jsonb,
    status              varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled')),
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, tool_code)
);

-- -----------------------------------------------------------------------------
-- SOP / workflow definitions and immutable versions
-- -----------------------------------------------------------------------------
CREATE TABLE fc_workflow_definition (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid NOT NULL REFERENCES fc_organization(id),
    project_id      uuid REFERENCES fc_project(id),
    workflow_code   varchar(100) NOT NULL,
    name            varchar(200) NOT NULL,
    category        varchar(40) NOT NULL CHECK (category IN ('product_delivery','feature_iteration','bugfix','refactor','maintenance','custom')),
    description     text,
    status          varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled','archived')),
    created_by      uuid REFERENCES fc_user(id),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, workflow_code)
);

CREATE TABLE fc_workflow_version (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    workflow_id         uuid NOT NULL REFERENCES fc_workflow_definition(id) ON DELETE CASCADE,
    version_no          integer NOT NULL CHECK (version_no > 0),
    spec_schema_version varchar(40) NOT NULL DEFAULT '1.0',
    spec_json           jsonb NOT NULL,
    checksum            varchar(128) NOT NULL,
    status              varchar(20) NOT NULL DEFAULT 'draft' CHECK (status IN ('draft','published','deprecated')),
    published_by        uuid REFERENCES fc_user(id),
    published_at        timestamptz,
    created_by          uuid REFERENCES fc_user(id),
    created_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (workflow_id, version_no),
    UNIQUE (workflow_id, checksum),
    CHECK ((status <> 'published') OR (published_at IS NOT NULL))
);
CREATE INDEX idx_fc_workflow_version_org_status ON fc_workflow_version(organization_id, status);

CREATE TABLE fc_workflow_node (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    workflow_version_id uuid NOT NULL REFERENCES fc_workflow_version(id) ON DELETE CASCADE,
    node_key            varchar(120) NOT NULL,
    node_type           varchar(40) NOT NULL,
    name                varchar(200) NOT NULL,
    agent_version_id    uuid REFERENCES fc_agent_version(id),
    config              jsonb NOT NULL DEFAULT '{}'::jsonb,
    input_mapping       jsonb NOT NULL DEFAULT '{}'::jsonb,
    output_schema       jsonb NOT NULL DEFAULT '{}'::jsonb,
    retry_policy        jsonb NOT NULL DEFAULT '{"maximumAttempts":1}'::jsonb,
    timeout_seconds     integer NOT NULL DEFAULT 900 CHECK (timeout_seconds > 0),
    budget_config       jsonb NOT NULL DEFAULT '{}'::jsonb,
    position_x          numeric(12,2),
    position_y          numeric(12,2),
    created_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (workflow_version_id, node_key)
);
CREATE INDEX idx_fc_workflow_node_version ON fc_workflow_node(workflow_version_id);

CREATE TABLE fc_workflow_edge (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    workflow_version_id uuid NOT NULL REFERENCES fc_workflow_version(id) ON DELETE CASCADE,
    edge_key            varchar(120) NOT NULL,
    from_node_key       varchar(120) NOT NULL,
    to_node_key         varchar(120) NOT NULL,
    edge_type           varchar(30) NOT NULL DEFAULT 'sequence' CHECK (edge_type IN ('sequence','condition','parallel','join','error')),
    condition_expr      jsonb NOT NULL DEFAULT '{}'::jsonb,
    sort_order          integer NOT NULL DEFAULT 0,
    created_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (workflow_version_id, edge_key),
    CHECK (from_node_key <> to_node_key)
);
CREATE INDEX idx_fc_workflow_edge_from ON fc_workflow_edge(workflow_version_id, from_node_key);
CREATE INDEX idx_fc_workflow_edge_to ON fc_workflow_edge(workflow_version_id, to_node_key);

-- -----------------------------------------------------------------------------
-- Requirements, tasks and artifacts
-- -----------------------------------------------------------------------------
CREATE TABLE fc_requirement (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    project_id          uuid NOT NULL REFERENCES fc_project(id),
    requirement_key     varchar(80) NOT NULL,
    title               varchar(300) NOT NULL,
    requirement_type    varchar(30) NOT NULL DEFAULT 'feature' CHECK (requirement_type IN ('product','feature','bug','tech_debt','change')),
    priority            varchar(20) NOT NULL DEFAULT 'medium' CHECK (priority IN ('critical','high','medium','low')),
    status              varchar(30) NOT NULL DEFAULT 'draft' CHECK (status IN ('draft','analyzing','waiting_approval','approved','in_progress','completed','rejected','cancelled')),
    current_version_no  integer NOT NULL DEFAULT 1,
    owner_user_id       uuid REFERENCES fc_user(id),
    created_by          uuid REFERENCES fc_user(id),
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    deleted_at          timestamptz,
    UNIQUE (project_id, requirement_key)
);
CREATE INDEX idx_fc_requirement_project_status ON fc_requirement(project_id, status) WHERE deleted_at IS NULL;
CREATE INDEX idx_fc_requirement_org_created ON fc_requirement(organization_id, created_at DESC);

CREATE TABLE fc_requirement_version (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    requirement_id      uuid NOT NULL REFERENCES fc_requirement(id) ON DELETE CASCADE,
    version_no          integer NOT NULL CHECK (version_no > 0),
    raw_input           jsonb NOT NULL DEFAULT '{}'::jsonb,
    prd_markdown        text,
    prd_json            jsonb NOT NULL DEFAULT '{}'::jsonb,
    user_stories        jsonb NOT NULL DEFAULT '[]'::jsonb,
    acceptance_criteria jsonb NOT NULL DEFAULT '[]'::jsonb,
    open_questions      jsonb NOT NULL DEFAULT '[]'::jsonb,
    quality_summary     jsonb NOT NULL DEFAULT '{}'::jsonb,
    checksum            varchar(128),
    created_by_type     varchar(20) NOT NULL DEFAULT 'user' CHECK (created_by_type IN ('user','agent','system')),
    created_by          uuid REFERENCES fc_user(id),
    created_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (requirement_id, version_no)
);
CREATE INDEX idx_fc_requirement_version_req ON fc_requirement_version(requirement_id, version_no DESC);

CREATE TABLE fc_development_task (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    project_id          uuid NOT NULL REFERENCES fc_project(id),
    requirement_id      uuid REFERENCES fc_requirement(id),
    run_id              uuid,
    task_key            varchar(100) NOT NULL,
    title               varchar(300) NOT NULL,
    description         text,
    task_type           varchar(30) NOT NULL CHECK (task_type IN ('frontend','backend','database','integration','devops','test','documentation','other')),
    status              varchar(30) NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','ready','running','waiting_review','done','blocked','cancelled')),
    priority            varchar(20) NOT NULL DEFAULT 'medium' CHECK (priority IN ('critical','high','medium','low')),
    input_artifacts     jsonb NOT NULL DEFAULT '[]'::jsonb,
    output_artifacts    jsonb NOT NULL DEFAULT '[]'::jsonb,
    acceptance_criteria jsonb NOT NULL DEFAULT '[]'::jsonb,
    assigned_agent_id   uuid REFERENCES fc_agent_definition(id),
    repository_id       uuid REFERENCES fc_repository(id),
    target_branch       varchar(255),
    created_by          uuid REFERENCES fc_user(id),
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (project_id, task_key)
);
CREATE INDEX idx_fc_development_task_project_status ON fc_development_task(project_id, status);

CREATE TABLE fc_task_dependency (
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    task_id             uuid NOT NULL REFERENCES fc_development_task(id) ON DELETE CASCADE,
    depends_on_task_id  uuid NOT NULL REFERENCES fc_development_task(id) ON DELETE CASCADE,
    dependency_type     varchar(20) NOT NULL DEFAULT 'finish_to_start' CHECK (dependency_type IN ('finish_to_start','start_to_start')),
    created_at          timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (task_id, depends_on_task_id),
    CHECK (task_id <> depends_on_task_id)
);

CREATE TABLE fc_artifact (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    project_id          uuid NOT NULL REFERENCES fc_project(id),
    requirement_id      uuid REFERENCES fc_requirement(id),
    run_id              uuid,
    task_id             uuid REFERENCES fc_development_task(id),
    artifact_key        varchar(160) NOT NULL,
    artifact_type       varchar(60) NOT NULL,
    name                varchar(300) NOT NULL,
    version_no          integer NOT NULL DEFAULT 1 CHECK (version_no > 0),
    storage_uri         varchar(1500) NOT NULL,
    content_type        varchar(200),
    file_size_bytes     bigint CHECK (file_size_bytes IS NULL OR file_size_bytes >= 0),
    checksum            varchar(128) NOT NULL,
    metadata            jsonb NOT NULL DEFAULT '{}'::jsonb,
    source_node_key     varchar(120),
    created_by_type     varchar(20) NOT NULL CHECK (created_by_type IN ('user','agent','system')),
    created_by          uuid REFERENCES fc_user(id),
    created_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (project_id, artifact_key, version_no)
);
CREATE INDEX idx_fc_artifact_project_type ON fc_artifact(project_id, artifact_type, created_at DESC);
CREATE INDEX idx_fc_artifact_run ON fc_artifact(run_id);
CREATE INDEX idx_fc_artifact_requirement ON fc_artifact(requirement_id);

-- -----------------------------------------------------------------------------
-- Workflow runs, node executions, attempts and approvals
-- -----------------------------------------------------------------------------
CREATE TABLE fc_workflow_run (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    project_id          uuid NOT NULL REFERENCES fc_project(id),
    workflow_version_id uuid NOT NULL REFERENCES fc_workflow_version(id),
    requirement_id      uuid REFERENCES fc_requirement(id),
    run_no              bigint GENERATED ALWAYS AS IDENTITY,
    display_name        varchar(300) NOT NULL,
    status              varchar(30) NOT NULL DEFAULT 'created' CHECK (status IN ('created','queued','running','waiting_approval','paused','blocked','failed','completed','cancelled','terminated')),
    trigger_type        varchar(30) NOT NULL DEFAULT 'manual' CHECK (trigger_type IN ('manual','api','webhook','schedule','retry')),
    temporal_namespace  varchar(120) NOT NULL DEFAULT 'forgecore',
    temporal_workflow_id varchar(255) NOT NULL UNIQUE,
    temporal_run_id     varchar(255),
    spec_snapshot       jsonb NOT NULL,
    input_snapshot      jsonb NOT NULL DEFAULT '{}'::jsonb,
    current_node_key    varchar(120),
    started_by          uuid REFERENCES fc_user(id),
    started_at          timestamptz,
    completed_at        timestamptz,
    error_code          varchar(100),
    error_message       text,
    total_tokens        bigint NOT NULL DEFAULT 0,
    total_cost          numeric(18,6) NOT NULL DEFAULT 0,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, run_no)
);
CREATE INDEX idx_fc_workflow_run_project_status ON fc_workflow_run(project_id, status, created_at DESC);
CREATE INDEX idx_fc_workflow_run_requirement ON fc_workflow_run(requirement_id, created_at DESC);
CREATE INDEX idx_fc_workflow_run_org_created ON fc_workflow_run(organization_id, created_at DESC);

ALTER TABLE fc_artifact ADD CONSTRAINT fk_fc_artifact_run FOREIGN KEY (run_id) REFERENCES fc_workflow_run(id);

CREATE TABLE fc_node_execution (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    run_id              uuid NOT NULL REFERENCES fc_workflow_run(id) ON DELETE CASCADE,
    node_key            varchar(120) NOT NULL,
    node_type           varchar(40) NOT NULL,
    iteration_no        integer NOT NULL DEFAULT 0 CHECK (iteration_no >= 0),
    status              varchar(30) NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','ready','running','waiting_approval','succeeded','failed','skipped','cancelled','blocked')),
    input_snapshot      jsonb NOT NULL DEFAULT '{}'::jsonb,
    output_snapshot     jsonb NOT NULL DEFAULT '{}'::jsonb,
    feedback_snapshot   jsonb NOT NULL DEFAULT '[]'::jsonb,
    retry_count         integer NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    started_at          timestamptz,
    completed_at        timestamptz,
    error_code          varchar(100),
    error_message       text,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (run_id, node_key, iteration_no)
);
CREATE INDEX idx_fc_node_execution_run_status ON fc_node_execution(run_id, status);

CREATE TABLE fc_execution_attempt (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    node_execution_id   uuid NOT NULL REFERENCES fc_node_execution(id) ON DELETE CASCADE,
    attempt_no          integer NOT NULL CHECK (attempt_no > 0),
    executor_type       varchar(20) NOT NULL CHECK (executor_type IN ('api','cli','script','git','test','deploy')),
    executor_name       varchar(160),
    agent_version_id    uuid REFERENCES fc_agent_version(id),
    model_code          varchar(160),
    status              varchar(30) NOT NULL DEFAULT 'queued' CHECK (status IN ('queued','running','succeeded','failed','timeout','cancelled')),
    temporal_activity_id varchar(255),
    input_checksum      varchar(128),
    output_summary      jsonb NOT NULL DEFAULT '{}'::jsonb,
    log_uri             varchar(1500),
    error_code          varchar(100),
    error_message       text,
    input_tokens        bigint NOT NULL DEFAULT 0,
    output_tokens       bigint NOT NULL DEFAULT 0,
    total_cost          numeric(18,6) NOT NULL DEFAULT 0,
    started_at          timestamptz,
    completed_at        timestamptz,
    created_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (node_execution_id, attempt_no)
);
CREATE INDEX idx_fc_execution_attempt_status ON fc_execution_attempt(status, created_at DESC);

CREATE TABLE fc_approval (
    id                      uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id         uuid NOT NULL REFERENCES fc_organization(id),
    project_id              uuid NOT NULL REFERENCES fc_project(id),
    run_id                  uuid NOT NULL REFERENCES fc_workflow_run(id) ON DELETE CASCADE,
    node_execution_id       uuid REFERENCES fc_node_execution(id),
    delivery_id             uuid,
    approval_code           varchar(100) NOT NULL,
    approval_type           varchar(40) NOT NULL CHECK (approval_type IN ('business','prd','prototype','ui','architecture','quality','release','exception')),
    status                  varchar(30) NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','approved','rejected','cancelled','expired')),
    requested_by            uuid REFERENCES fc_user(id),
    approver_user_id        uuid REFERENCES fc_user(id),
    decision                varchar(20) CHECK (decision IN ('approve','reject','request_changes','cancel')),
    comment                 text,
    artifact_snapshot       jsonb NOT NULL DEFAULT '[]'::jsonb,
    decision_payload        jsonb NOT NULL DEFAULT '{}'::jsonb,
    decided_at              timestamptz,
    due_at                  timestamptz,
    created_at              timestamptz NOT NULL DEFAULT now(),
    CHECK ((status NOT IN ('approved','rejected')) OR (decided_at IS NOT NULL AND approver_user_id IS NOT NULL))
);
CREATE INDEX idx_fc_approval_pending ON fc_approval(organization_id, status, due_at) WHERE status = 'pending';
CREATE INDEX idx_fc_approval_run ON fc_approval(run_id, created_at DESC);

-- -----------------------------------------------------------------------------
-- Quality rules, tests and delivery
-- -----------------------------------------------------------------------------
CREATE TABLE fc_quality_rule (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    project_id          uuid REFERENCES fc_project(id),
    rule_code           varchar(120) NOT NULL,
    name                varchar(200) NOT NULL,
    category            varchar(40) NOT NULL CHECK (category IN ('build','test','security','coverage','api_contract','database','ui','performance','policy','custom')),
    severity            varchar(20) NOT NULL CHECK (severity IN ('blocker','critical','major','minor','warning','info')),
    rule_config         jsonb NOT NULL DEFAULT '{}'::jsonb,
    is_blocking         boolean NOT NULL DEFAULT true,
    enabled             boolean NOT NULL DEFAULT true,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, project_id, rule_code)
);

CREATE TABLE fc_quality_check (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    project_id          uuid NOT NULL REFERENCES fc_project(id),
    run_id              uuid NOT NULL REFERENCES fc_workflow_run(id) ON DELETE CASCADE,
    node_execution_id   uuid REFERENCES fc_node_execution(id),
    quality_rule_id     uuid REFERENCES fc_quality_rule(id),
    check_code          varchar(120) NOT NULL,
    status              varchar(20) NOT NULL CHECK (status IN ('passed','failed','warning','skipped','error')),
    is_blocking         boolean NOT NULL DEFAULT false,
    summary             text,
    report_artifact_id  uuid REFERENCES fc_artifact(id),
    details             jsonb NOT NULL DEFAULT '{}'::jsonb,
    checked_at          timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_fc_quality_rule_project_scope
    ON fc_quality_rule(organization_id, COALESCE(project_id, '00000000-0000-0000-0000-000000000000'::uuid), rule_code);
CREATE INDEX idx_fc_quality_check_run ON fc_quality_check(run_id, checked_at DESC);

CREATE TABLE fc_test_case (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    project_id          uuid NOT NULL REFERENCES fc_project(id),
    requirement_id      uuid REFERENCES fc_requirement(id),
    test_key            varchar(120) NOT NULL,
    title               varchar(300) NOT NULL,
    test_type           varchar(30) NOT NULL CHECK (test_type IN ('unit','integration','api','e2e','ui_visual','performance','security','regression','uat')),
    preconditions       text,
    steps               jsonb NOT NULL DEFAULT '[]'::jsonb,
    expected_result     jsonb NOT NULL DEFAULT '{}'::jsonb,
    automation_ref      varchar(1000),
    status              varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled','deprecated')),
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (project_id, test_key)
);

CREATE TABLE fc_test_execution (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    project_id          uuid NOT NULL REFERENCES fc_project(id),
    run_id              uuid NOT NULL REFERENCES fc_workflow_run(id) ON DELETE CASCADE,
    test_case_id        uuid REFERENCES fc_test_case(id),
    test_type           varchar(30) NOT NULL,
    status              varchar(20) NOT NULL CHECK (status IN ('passed','failed','skipped','error','running')),
    duration_ms         bigint,
    report_uri          varchar(1500),
    stdout_uri          varchar(1500),
    details             jsonb NOT NULL DEFAULT '{}'::jsonb,
    started_at          timestamptz,
    completed_at        timestamptz,
    created_at          timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_fc_test_execution_run ON fc_test_execution(run_id, status);

CREATE TABLE fc_deployment_environment (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    project_id          uuid NOT NULL REFERENCES fc_project(id),
    environment_code    varchar(80) NOT NULL,
    name                varchar(160) NOT NULL,
    environment_type    varchar(20) NOT NULL CHECK (environment_type IN ('development','test','staging','production')),
    deployment_target   varchar(500),
    secret_ref          varchar(500),
    policy              jsonb NOT NULL DEFAULT '{}'::jsonb,
    status              varchar(20) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled')),
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (project_id, environment_code)
);

CREATE TABLE fc_delivery (
    id                      uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id         uuid NOT NULL REFERENCES fc_organization(id),
    project_id              uuid NOT NULL REFERENCES fc_project(id),
    run_id                  uuid NOT NULL REFERENCES fc_workflow_run(id),
    repository_id           uuid NOT NULL REFERENCES fc_repository(id),
    environment_id          uuid REFERENCES fc_deployment_environment(id),
    source_branch            varchar(255) NOT NULL,
    target_branch            varchar(255) NOT NULL,
    commit_sha               varchar(64),
    merge_request_iid        bigint,
    merge_request_url        varchar(1000),
    pipeline_id              bigint,
    pipeline_url             varchar(1000),
    version_tag              varchar(160),
    deployment_reference     varchar(500),
    status                   varchar(30) NOT NULL DEFAULT 'created' CHECK (status IN ('created','pr_open','pipeline_running','ready_for_acceptance','accepted','release_pending','deployed','failed','rolled_back','cancelled')),
    release_approved_by      uuid REFERENCES fc_user(id),
    release_approved_at      timestamptz,
    summary                  jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at               timestamptz NOT NULL DEFAULT now(),
    updated_at               timestamptz NOT NULL DEFAULT now(),
    UNIQUE (run_id, repository_id)
);
CREATE INDEX idx_fc_delivery_project_status ON fc_delivery(project_id, status, created_at DESC);
CREATE INDEX idx_fc_delivery_mr ON fc_delivery(repository_id, merge_request_iid);

-- -----------------------------------------------------------------------------
-- Knowledge, usage, audit, outbox, idempotency and notifications
-- -----------------------------------------------------------------------------
CREATE TABLE fc_knowledge_document (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    project_id          uuid REFERENCES fc_project(id),
    title               varchar(300) NOT NULL,
    source_type         varchar(30) NOT NULL CHECK (source_type IN ('upload','git','url','manual','integration')),
    source_uri          varchar(1500),
    storage_uri         varchar(1500),
    checksum            varchar(128),
    version_no          integer NOT NULL DEFAULT 1,
    access_scope        jsonb NOT NULL DEFAULT '{}'::jsonb,
    indexing_status     varchar(20) NOT NULL DEFAULT 'pending' CHECK (indexing_status IN ('pending','processing','indexed','failed','expired')),
    valid_from          timestamptz,
    valid_until         timestamptz,
    metadata            jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_by          uuid REFERENCES fc_user(id),
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_fc_knowledge_document_scope ON fc_knowledge_document(organization_id, project_id, indexing_status);

CREATE TABLE fc_knowledge_chunk (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    document_id         uuid NOT NULL REFERENCES fc_knowledge_document(id) ON DELETE CASCADE,
    chunk_no            integer NOT NULL,
    content             text NOT NULL,
    token_count         integer,
    embedding_ref       varchar(500),
    metadata            jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (document_id, chunk_no)
);
CREATE INDEX idx_fc_knowledge_chunk_document ON fc_knowledge_chunk(document_id, chunk_no);

CREATE TABLE fc_model_usage (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    project_id          uuid REFERENCES fc_project(id),
    run_id              uuid REFERENCES fc_workflow_run(id),
    node_execution_id   uuid REFERENCES fc_node_execution(id),
    attempt_id          uuid REFERENCES fc_execution_attempt(id),
    provider_code       varchar(80) NOT NULL,
    model_code          varchar(160) NOT NULL,
    input_tokens        bigint NOT NULL DEFAULT 0,
    output_tokens       bigint NOT NULL DEFAULT 0,
    cached_tokens       bigint NOT NULL DEFAULT 0,
    cost_amount         numeric(18,6) NOT NULL DEFAULT 0,
    currency            char(3) NOT NULL DEFAULT 'USD',
    latency_ms          bigint,
    request_id          varchar(255),
    usage_detail        jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at          timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_fc_model_usage_org_time ON fc_model_usage(organization_id, created_at DESC);
CREATE INDEX idx_fc_model_usage_project_time ON fc_model_usage(project_id, created_at DESC);
CREATE INDEX idx_fc_model_usage_run ON fc_model_usage(run_id);

CREATE TABLE fc_audit_event (
    id                  bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    project_id          uuid REFERENCES fc_project(id),
    actor_type          varchar(20) NOT NULL CHECK (actor_type IN ('user','agent','system','service')),
    actor_id            varchar(200),
    action              varchar(120) NOT NULL,
    resource_type       varchar(80) NOT NULL,
    resource_id         varchar(200) NOT NULL,
    run_id              uuid,
    correlation_id      varchar(120),
    source_ip           inet,
    user_agent          varchar(500),
    before_snapshot     jsonb,
    after_snapshot      jsonb,
    metadata            jsonb NOT NULL DEFAULT '{}'::jsonb,
    occurred_at         timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_fc_audit_event_org_time ON fc_audit_event(organization_id, occurred_at DESC);
CREATE INDEX idx_fc_audit_event_resource ON fc_audit_event(resource_type, resource_id, occurred_at DESC);
CREATE INDEX idx_fc_audit_event_run ON fc_audit_event(run_id, occurred_at);

CREATE TABLE fc_outbox_event (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    aggregate_type      varchar(80) NOT NULL,
    aggregate_id        varchar(200) NOT NULL,
    event_type          varchar(120) NOT NULL,
    payload             jsonb NOT NULL,
    status              varchar(20) NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','publishing','published','failed')),
    attempts            integer NOT NULL DEFAULT 0,
    available_at        timestamptz NOT NULL DEFAULT now(),
    published_at        timestamptz,
    last_error          text,
    created_at          timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_fc_outbox_pending ON fc_outbox_event(status, available_at, created_at) WHERE status IN ('pending','failed');

CREATE TABLE fc_idempotency_record (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    scope               varchar(120) NOT NULL,
    idempotency_key     varchar(200) NOT NULL,
    request_hash        varchar(128) NOT NULL,
    response_status     integer,
    response_body       jsonb,
    resource_id         varchar(200),
    status              varchar(20) NOT NULL DEFAULT 'in_progress' CHECK (status IN ('in_progress','completed','failed')),
    expires_at          timestamptz NOT NULL,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organization_id, scope, idempotency_key)
);
CREATE INDEX idx_fc_idempotency_expiry ON fc_idempotency_record(expires_at);

CREATE TABLE fc_notification (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     uuid NOT NULL REFERENCES fc_organization(id),
    user_id             uuid NOT NULL REFERENCES fc_user(id) ON DELETE CASCADE,
    notification_type   varchar(60) NOT NULL,
    title               varchar(300) NOT NULL,
    body                text,
    resource_type       varchar(80),
    resource_id         varchar(200),
    read_at             timestamptz,
    created_at          timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_fc_notification_user_unread ON fc_notification(user_id, created_at DESC) WHERE read_at IS NULL;

-- -----------------------------------------------------------------------------
-- updated_at triggers
-- -----------------------------------------------------------------------------
DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY[
        'fc_organization','fc_department','fc_user','fc_role','fc_project','fc_repository',
        'fc_model_provider','fc_model_config','fc_agent_definition','fc_tool_definition',
        'fc_workflow_definition','fc_requirement','fc_development_task','fc_node_execution',
        'fc_quality_rule','fc_test_case','fc_deployment_environment','fc_delivery',
        'fc_knowledge_document','fc_idempotency_record'
    ] LOOP
        EXECUTE format('DROP TRIGGER IF EXISTS trg_%I_updated_at ON %I', t, t);
        EXECUTE format('CREATE TRIGGER trg_%I_updated_at BEFORE UPDATE ON %I FOR EACH ROW EXECUTE FUNCTION forgecore.set_updated_at()', t, t);
    END LOOP;
END $$;

-- Add any organization-scoped foreign keys that are intentionally deferred to avoid
-- circular table creation dependencies.
ALTER TABLE fc_user_role
    ADD CONSTRAINT fk_fc_user_role_project FOREIGN KEY (project_id) REFERENCES fc_project(id);
ALTER TABLE fc_development_task
    ADD CONSTRAINT fk_fc_development_task_run FOREIGN KEY (run_id) REFERENCES fc_workflow_run(id);
ALTER TABLE fc_approval
    ADD CONSTRAINT fk_fc_approval_delivery FOREIGN KEY (delivery_id) REFERENCES fc_delivery(id);
ALTER TABLE fc_workflow_edge
    ADD CONSTRAINT fk_fc_workflow_edge_from_node FOREIGN KEY (workflow_version_id, from_node_key)
    REFERENCES fc_workflow_node(workflow_version_id, node_key) ON DELETE CASCADE;
ALTER TABLE fc_workflow_edge
    ADD CONSTRAINT fk_fc_workflow_edge_to_node FOREIGN KEY (workflow_version_id, to_node_key)
    REFERENCES fc_workflow_node(workflow_version_id, node_key) ON DELETE CASCADE;

-- Prevent mutation of immutable/published records at the database boundary.
CREATE OR REPLACE FUNCTION forgecore.reject_published_version_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'published' AND (to_jsonb(NEW) - 'status') IS DISTINCT FROM (to_jsonb(OLD) - 'status') THEN
        RAISE EXCEPTION 'published version content is immutable';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_fc_agent_version_immutable
BEFORE UPDATE ON fc_agent_version FOR EACH ROW
EXECUTE FUNCTION forgecore.reject_published_version_mutation();
CREATE TRIGGER trg_fc_workflow_version_immutable
BEFORE UPDATE ON fc_workflow_version FOR EACH ROW
EXECUTE FUNCTION forgecore.reject_published_version_mutation();

CREATE OR REPLACE FUNCTION forgecore.reject_published_version_delete()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'published' THEN
        RAISE EXCEPTION 'published version cannot be deleted';
    END IF;
    RETURN OLD;
END;
$$;
CREATE TRIGGER trg_fc_agent_version_no_delete
BEFORE DELETE ON fc_agent_version FOR EACH ROW
EXECUTE FUNCTION forgecore.reject_published_version_delete();
CREATE TRIGGER trg_fc_workflow_version_no_delete
BEFORE DELETE ON fc_workflow_version FOR EACH ROW
EXECUTE FUNCTION forgecore.reject_published_version_delete();

CREATE OR REPLACE FUNCTION forgecore.require_workflow_draft_for_graph_change()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE v_id uuid; v_status varchar(20);
BEGIN
    v_id := COALESCE(NEW.workflow_version_id, OLD.workflow_version_id);
    SELECT status INTO v_status FROM fc_workflow_version WHERE id = v_id;
    IF v_status IS DISTINCT FROM 'draft' THEN
        RAISE EXCEPTION 'workflow graph can only be changed while version is draft';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_fc_workflow_node_draft_only
BEFORE INSERT OR UPDATE OR DELETE ON fc_workflow_node FOR EACH ROW
EXECUTE FUNCTION forgecore.require_workflow_draft_for_graph_change();
CREATE TRIGGER trg_fc_workflow_edge_draft_only
BEFORE INSERT OR UPDATE OR DELETE ON fc_workflow_edge FOR EACH ROW
EXECUTE FUNCTION forgecore.require_workflow_draft_for_graph_change();

CREATE OR REPLACE FUNCTION forgecore.reject_append_only_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'append-only record cannot be updated or deleted';
END;
$$;
CREATE TRIGGER trg_fc_audit_event_append_only
BEFORE UPDATE OR DELETE ON fc_audit_event FOR EACH ROW
EXECUTE FUNCTION forgecore.reject_append_only_mutation();
CREATE TRIGGER trg_fc_requirement_version_append_only
BEFORE UPDATE OR DELETE ON fc_requirement_version FOR EACH ROW
EXECUTE FUNCTION forgecore.reject_append_only_mutation();
CREATE TRIGGER trg_fc_artifact_append_only
BEFORE UPDATE OR DELETE ON fc_artifact FOR EACH ROW
EXECUTE FUNCTION forgecore.reject_append_only_mutation();

-- Recommended seed permissions (insert once per environment; adjust to enterprise policy).
INSERT INTO fc_permission(permission_code, resource, action, description) VALUES
('project.read','project','read','View project'),
('project.write','project','write','Create/update project'),
('requirement.read','requirement','read','View requirements'),
('requirement.write','requirement','write','Create/update requirements'),
('workflow.read','workflow','read','View SOP'),
('workflow.design','workflow','design','Edit SOP draft'),
('workflow.publish','workflow','publish','Publish SOP version'),
('run.create','run','create','Start workflow run'),
('run.cancel','run','cancel','Cancel workflow run'),
('approval.decide','approval','decide','Approve/reject human gate'),
('agent.manage','agent','manage','Manage Agent definitions'),
('model.manage','model','manage','Manage model configuration'),
('delivery.release','delivery','release','Approve production release'),
('audit.read','audit','read','Read audit events'),
('platform.admin','platform','admin','Platform administration')
ON CONFLICT (permission_code) DO NOTHING;

-- End of V001.

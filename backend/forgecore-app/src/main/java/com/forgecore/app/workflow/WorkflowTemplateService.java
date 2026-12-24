package com.forgecore.app.workflow;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.common.ApiMaps;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.domain.workflow.NodeType;
import com.forgecore.domain.workflow.ValidationIssue;
import com.forgecore.domain.workflow.ValidationReport;
import com.forgecore.domain.workflow.WorkflowEdge;
import com.forgecore.domain.workflow.WorkflowGraph;
import com.forgecore.domain.workflow.WorkflowGraphValidator;
import com.forgecore.domain.workflow.WorkflowNode;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class WorkflowTemplateService {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private static final TypeReference<TemplateBundle> BUNDLE = new TypeReference<>() {};
  private static final Set<String> CATEGORIES = Set.of("product_delivery", "feature_iteration", "bugfix", "refactor", "maintenance", "custom");
  private static final List<String> DEFAULT_TOOLS = List.of("git", "file", "shell", "test", "artifact");
  private static final Set<String> DEFAULT_TOOL_CODES = Set.copyOf(DEFAULT_TOOLS);
  private final TenantDatabase db;
  private final ObjectMapper json;

  public WorkflowTemplateService(TenantDatabase db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  public List<Map<String,Object>> list(UUID org, UUID projectId) {
    ensureBuiltInTemplates(org);
    return db.inTenant(org, jdbc -> {
      List<Map<String,Object>> rows = jdbc.queryForList("""
          SELECT t.id AS template_id, t.template_code, t.name, t.category, t.description, t.scope,
                 t.project_id, t.status, t.created_at, t.updated_at,
                 v.id AS version_id, v.version_no, v.published_at
          FROM forgecore.fc_workflow_template t
          LEFT JOIN LATERAL (
            SELECT id, version_no, published_at
            FROM forgecore.fc_workflow_template_version
            WHERE template_id = t.id AND status = 'published'
            ORDER BY version_no DESC LIMIT 1
          ) v ON true
          WHERE t.organization_id = ? AND t.status <> 'archived'
            AND (t.project_id IS NULL OR (?::uuid IS NOT NULL AND t.project_id = ?))
          ORDER BY CASE t.scope WHEN 'built_in' THEN 0 WHEN 'organization' THEN 1 ELSE 2 END, t.name
          """, org, projectId, projectId);
      return rows.stream().map(this::legacyListRow).toList();
    });
  }

  public Map<String,Object> get(UUID org, UUID templateId) {
    ensureBuiltInTemplates(org);
    return db.inTenant(org, jdbc -> {
      Map<String,Object> template = jdbc.queryForList("""
          SELECT id AS template_id, template_code, name, category, description, scope, project_id, status, created_at, updated_at
          FROM forgecore.fc_workflow_template WHERE organization_id = ? AND id = ?
          """, org, templateId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow template not found"));
      Map<String,Object> out = legacyListRow(template);
      List<Map<String,Object>> versions = jdbc.queryForList("""
          SELECT id, version_no, status, checksum, published_at, created_at
          FROM forgecore.fc_workflow_template_version
          WHERE organization_id = ? AND template_id = ? ORDER BY version_no DESC
          """, org, templateId);
      out.put("versions", ApiMaps.camel(versions));
      Map<String,Object> published = jdbc.queryForList("""
          SELECT id, version_no, bundle::text AS bundle, parameter_schema::text AS parameter_schema,
                 requirements::text AS requirements, checksum, published_at
          FROM forgecore.fc_workflow_template_version
          WHERE organization_id = ? AND template_id = ? AND status = 'published'
          ORDER BY version_no DESC LIMIT 1
          """, org, templateId).stream().findFirst().orElse(null);
      if (published != null) out.put("published", versionView(published));
      return out;
    });
  }

  public Map<String,Object> create(UUID org, UUID user, CreateTemplateRequest request) {
    if (request == null || blank(request.templateCode()) || blank(request.name())) throw new IllegalArgumentException("templateCode and name are required");
    String category = blank(request.category()) ? "custom" : request.category().trim();
    if (!CATEGORIES.contains(category)) throw new IllegalArgumentException("Unsupported workflow template category");
    String scope = blank(request.scope()) ? (request.projectId() == null ? "organization" : "project") : request.scope().trim();
    if (!Set.of("organization", "project").contains(scope)) throw new IllegalArgumentException("Template scope must be organization or project");
    if ("project".equals(scope) && request.projectId() == null) throw new IllegalArgumentException("Project scoped templates require projectId");
    TemplateBundle bundle = normalizeBundle(request.bundle());
    Map<String,Object> result = db.inTenant(org, jdbc -> {
      if (request.projectId() != null) requireProject(jdbc, org, request.projectId());
      String code = request.templateCode().trim().toUpperCase(Locale.ROOT);
      Integer exists = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_workflow_template WHERE organization_id = ? AND template_code = ?", Integer.class, org, code);
      if (exists != null && exists > 0) throw new IllegalArgumentException("Workflow template code already exists: " + code);
      UUID templateId = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_workflow_template(id, organization_id, project_id, template_code, name, category, description, scope, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'active', ?)",
          templateId, org, request.projectId(), code, request.name().trim(), category, request.description(), scope, user);
      insertVersion(jdbc, org, templateId, 1, bundle, "draft", user, null);
      audit(jdbc, org, request.projectId(), user, "workflow_template.created", "workflow_template", templateId);
      return Map.<String,Object>of("templateId", templateId);
    });
    return get(org, asUuid(result.get("templateId")));
  }

  public Map<String,Object> createVersion(UUID org, UUID user, UUID templateId, TemplateVersionRequest request) {
    if (request == null || request.bundle() == null) throw new IllegalArgumentException("template bundle is required");
    TemplateBundle bundle = normalizeBundle(request.bundle());
    return db.inTenant(org, jdbc -> {
      Map<String,Object> template = findTemplate(jdbc, org, templateId);
      int next = jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM forgecore.fc_workflow_template_version WHERE organization_id = ? AND template_id = ?", Integer.class, org, templateId);
      UUID versionId = insertVersion(jdbc, org, templateId, next, bundle, "draft", user, null);
      audit(jdbc, org, asUuid(template.get("project_id")), user, "workflow_template.version_created", "workflow_template_version", versionId);
      return versionView(findVersion(jdbc, org, versionId));
    });
  }

  public Map<String,Object> publishVersion(UUID org, UUID user, UUID versionId) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> version = findVersion(jdbc, org, versionId);
      if (!"draft".equals(String.valueOf(version.get("status")))) throw new IllegalArgumentException("Workflow template version is not a draft");
      UUID templateId = asUuid(version.get("template_id"));
      TemplateBundle bundle = readBundle(String.valueOf(version.get("bundle")));
      List<ValidationIssue> issues = validateBundle(bundle);
      if (issues.stream().anyMatch(issue -> issue.severity() == ValidationIssue.Severity.ERROR)) {
        throw new IllegalArgumentException("Workflow template validation failed: " + issues);
      }
      jdbc.update("UPDATE forgecore.fc_workflow_template_version SET status = 'deprecated' WHERE organization_id = ? AND template_id = ? AND status = 'published' AND id <> ?", org, templateId, versionId);
      int updated = jdbc.update("UPDATE forgecore.fc_workflow_template_version SET status = 'published', published_by = ?, published_at = now() WHERE organization_id = ? AND id = ? AND status = 'draft'", user, org, versionId);
      if (updated == 0) throw new IllegalStateException("Workflow template version changed concurrently");
      jdbc.update("UPDATE forgecore.fc_workflow_template SET updated_at = now() WHERE organization_id = ? AND id = ?", org, templateId);
      audit(jdbc, org, null, user, "workflow_template.version_published", "workflow_template_version", versionId);
      return versionView(findVersion(jdbc, org, versionId));
    });
  }

  public Map<String,Object> exportVersion(UUID org, UUID versionId) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> row = jdbc.queryForMap("""
          SELECT t.id AS template_id, t.template_code, t.name, t.category, t.description, t.scope, t.project_id,
                 v.id AS version_id, v.version_no, v.status, v.bundle::text AS bundle, v.checksum, v.published_at
          FROM forgecore.fc_workflow_template_version v
          JOIN forgecore.fc_workflow_template t ON t.id = v.template_id AND t.organization_id = v.organization_id
          WHERE v.organization_id = ? AND v.id = ?
          """, org, versionId);
      Map<String,Object> out = new LinkedHashMap<>();
      out.put("templateCode", row.get("template_code"));
      out.put("name", row.get("name"));
      out.put("category", row.get("category"));
      out.put("description", row.get("description"));
      out.put("scope", row.get("scope"));
      out.put("versionNo", row.get("version_no"));
      out.put("status", row.get("status"));
      out.put("checksum", row.get("checksum"));
      out.put("bundle", readBundle(String.valueOf(row.get("bundle"))));
      return out;
    });
  }

  public Map<String,Object> importTemplate(UUID org, UUID user, ImportTemplateRequest request) {
    if (request == null || blank(request.templateCode()) || blank(request.name()) || request.bundle() == null) throw new IllegalArgumentException("templateCode, name and bundle are required");
    ensureBuiltInTemplates(org);
    Map<String,Object> result = db.inTenant(org, jdbc -> {
      String code = request.templateCode().trim().toUpperCase(Locale.ROOT);
      List<Map<String,Object>> existing = jdbc.queryForList("SELECT id, project_id, scope FROM forgecore.fc_workflow_template WHERE organization_id = ? AND template_code = ?", org, code);
      UUID templateId;
      boolean created = false;
      if (existing.isEmpty()) {
        String scope = blank(request.scope()) ? (request.projectId() == null ? "organization" : "project") : request.scope().trim();
        if (!Set.of("organization", "project").contains(scope)) throw new IllegalArgumentException("Template scope must be organization or project");
        if (request.projectId() != null) requireProject(jdbc, org, request.projectId());
        templateId = UUID.randomUUID();
        String category = blank(request.category()) ? "custom" : request.category().trim();
        if (!CATEGORIES.contains(category)) throw new IllegalArgumentException("Unsupported workflow template category");
        jdbc.update("INSERT INTO forgecore.fc_workflow_template(id, organization_id, project_id, template_code, name, category, description, scope, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'active', ?)",
            templateId, org, request.projectId(), code, request.name().trim(), category, request.description(), scope, user);
        created = true;
      } else {
        templateId = asUuid(existing.getFirst().get("id"));
        if ("built_in".equals(String.valueOf(existing.getFirst().get("scope")))) throw new IllegalArgumentException("Built-in templates cannot be overwritten by import");
      }
      int next = jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM forgecore.fc_workflow_template_version WHERE organization_id = ? AND template_id = ?", Integer.class, org, templateId);
      UUID versionId = insertVersion(jdbc, org, templateId, next, normalizeBundle(request.bundle()), "draft", user, null);
      Map<String,Object> out = new LinkedHashMap<>();
      out.put("created", created);
      out.put("templateId", templateId);
      out.put("versionId", versionId);
      return out;
    });
    UUID templateId = asUuid(result.get("templateId"));
    UUID versionId = asUuid(result.get("versionId"));
    if (request.publish() == null || request.publish()) publishVersion(org, user, versionId);
    Map<String,Object> out = new LinkedHashMap<>(result);
    out.put("template", get(org, templateId));
    return out;
  }

  public Map<String,Object> saveWorkflowAsTemplate(UUID org, UUID user, UUID workflowId, UUID versionId, SaveAsTemplateRequest request) {
    Map<String,Object> saved = db.inTenant(org, jdbc -> {
      Map<String,Object> row = jdbc.queryForMap("""
          SELECT w.id AS workflow_id, w.project_id, w.workflow_code, w.name AS workflow_name, w.category, w.description,
                 v.status, v.spec_json::text AS spec_json
          FROM forgecore.fc_workflow_definition w
          JOIN forgecore.fc_workflow_version v ON v.workflow_id = w.id AND v.organization_id = w.organization_id
          WHERE w.organization_id = ? AND w.id = ? AND v.id = ?
          """, org, workflowId, versionId);
      WorkflowGraph graph = readGraph(String.valueOf(row.get("spec_json")));
      TemplateBundle bundle = bundleForGraph(graph, "由已有流程版本保存的可复用模板");
      String code = blank(request == null ? null : request.templateCode())
          ? String.valueOf(row.get("workflow_code")).toUpperCase(Locale.ROOT) + "_TPL"
          : request.templateCode().trim().toUpperCase(Locale.ROOT);
      String name = blank(request == null ? null : request.name()) ? String.valueOf(row.get("workflow_name")) + " 模板" : request.name().trim();
      String category = blank(request == null ? null : request.category()) ? String.valueOf(row.get("category")) : request.category().trim();
      if (!CATEGORIES.contains(category)) category = "custom";
      String description = blank(request == null ? null : request.description()) ? stringValue(row.get("description")) : request.description();
      List<Map<String,Object>> existing = jdbc.queryForList("SELECT id FROM forgecore.fc_workflow_template WHERE organization_id = ? AND template_code = ?", org, code);
      UUID templateId;
      if (existing.isEmpty()) {
        templateId = UUID.randomUUID();
        jdbc.update("INSERT INTO forgecore.fc_workflow_template(id, organization_id, project_id, template_code, name, category, description, scope, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'active', ?)",
            templateId, org, row.get("project_id"), code, name, category, description, row.get("project_id") == null ? "organization" : "project", user);
      } else {
        templateId = asUuid(existing.getFirst().get("id"));
      }
      int next = jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM forgecore.fc_workflow_template_version WHERE organization_id = ? AND template_id = ?", Integer.class, org, templateId);
      UUID templateVersionId = insertVersion(jdbc, org, templateId, next, bundle, "draft", user, null);
      Map<String,Object> out = new LinkedHashMap<>();
      out.put("templateId", templateId);
      out.put("versionId", templateVersionId);
      return out;
    });
    UUID templateId = asUuid(saved.get("templateId"));
    UUID templateVersionId = asUuid(saved.get("versionId"));
    if (request == null || request.publish() == null || request.publish()) publishVersion(org, user, templateVersionId);
    Map<String,Object> out = new LinkedHashMap<>(saved);
    out.put("template", get(org, templateId));
    return out;
  }

  public Map<String,Object> preflight(UUID org, UUID versionId, UUID projectId, String executorKind, String model) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> version = findVersion(jdbc, org, versionId);
      TemplateBundle bundle = readBundle(String.valueOf(version.get("bundle")));
      List<Map<String,Object>> blockers = new ArrayList<>();
      List<Map<String,Object>> warnings = new ArrayList<>();
      for (ValidationIssue issue : validateBundle(bundle)) {
        Map<String,Object> item = new LinkedHashMap<>();
        item.put("code", issue.code());
        item.put("message", issue.message());
        if (issue.severity() == ValidationIssue.Severity.ERROR) blockers.add(item); else warnings.add(item);
      }
      String cliKind = normalizeCliKind(blank(executorKind) ? "codex" : executorKind);
      if (!Set.of("codex", "deepseek-harness").contains(cliKind)) addIssue(blockers, "UNSUPPORTED_EXECUTOR", "Only codex and deepseek-harness are supported");
      for (Map<String,Object> agent : bundle.agents()) {
        for (String tool : stringList(agent.get("toolAllowlist"))) {
          if (DEFAULT_TOOL_CODES.contains(tool)) continue;
          Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_tool_definition WHERE organization_id = ? AND tool_code = ? AND status = 'active'", Integer.class, org, tool);
          if (count == null || count == 0) addIssue(blockers, "TOOL_NOT_CONFIGURED", "Tool definition is not active: " + tool);
        }
      }
      if (projectId != null) {
        requireProject(jdbc, org, projectId);
        Integer repositories = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project_repository pr JOIN forgecore.fc_repository r ON r.id = pr.repository_id AND r.organization_id = pr.organization_id WHERE pr.organization_id = ? AND pr.project_id = ? AND r.status = 'active'", Integer.class, org, projectId);
        if (repositories == null || repositories == 0) addIssue(warnings, "NO_ACTIVE_REPOSITORY", "项目尚未绑定可用仓库；需要代码修改的节点可能无法执行");
        Integer credentials = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_credential_binding WHERE organization_id = ? AND binding_type = 'agent_cli' AND status = 'active' AND (provider_kind = ? OR (? = 'deepseek-harness' AND provider_kind = 'dsh')) AND (project_id IS NULL OR project_id = ?) AND (expires_at IS NULL OR expires_at > now())", Integer.class, org, cliKind, cliKind, projectId);
        if (credentials == null || credentials == 0) addIssue(warnings, "NO_AGENT_CREDENTIAL", "项目未绑定 " + cliKind + " 凭据；如服务进程未提供环境密钥，执行将失败");
        Integer models = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_model_config mc JOIN forgecore.fc_model_provider mp ON mp.id = mc.provider_id AND mp.organization_id = mc.organization_id WHERE mc.organization_id = ? AND mc.status = 'active' AND mp.status = 'active'", Integer.class, org);
        if (models == null || models == 0 && blank(model)) addIssue(warnings, "NO_MODEL_CONFIG", "未配置可用模型；将依赖 CLI 默认模型");
      }
      Map<String,Object> out = new LinkedHashMap<>();
      out.put("ready", blockers.isEmpty());
      out.put("templateVersionId", versionId);
      out.put("projectId", projectId);
      out.put("executorKind", cliKind);
      out.put("blockers", blockers);
      out.put("warnings", warnings);
      out.put("nodeCount", bundle.graph() == null ? 0 : bundle.graph().nodes().size());
      out.put("agentCount", bundle.agents().size());
      return out;
    });
  }

  public ResolvedTemplate resolvePublished(UUID org, UUID templateVersionId, String templateCode) {
    ensureBuiltInTemplates(org);
    return db.inTenant(org, jdbc -> {
      Map<String,Object> row;
      if (templateVersionId != null) {
        row = jdbc.queryForList("""
            SELECT t.id AS template_id, t.template_code, t.name, t.category, t.description, t.scope, t.project_id, t.status AS template_status,
                   v.id AS version_id, v.version_no, v.status AS version_status, v.bundle::text AS bundle
            FROM forgecore.fc_workflow_template_version v
            JOIN forgecore.fc_workflow_template t ON t.id = v.template_id AND t.organization_id = v.organization_id
            WHERE v.organization_id = ? AND v.id = ?
            """, org, templateVersionId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow template version not found"));
      } else {
        String code = blank(templateCode) ? "LOCAL-01" : templateCode.trim().toUpperCase(Locale.ROOT);
        row = jdbc.queryForList("""
            SELECT t.id AS template_id, t.template_code, t.name, t.category, t.description, t.scope, t.project_id, t.status AS template_status,
                   v.id AS version_id, v.version_no, v.status AS version_status, v.bundle::text AS bundle
            FROM forgecore.fc_workflow_template t
            JOIN forgecore.fc_workflow_template_version v ON v.template_id = t.id AND v.organization_id = t.organization_id AND v.status = 'published'
            WHERE t.organization_id = ? AND t.template_code = ?
            ORDER BY v.version_no DESC LIMIT 1
            """, org, code).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow template not found: " + code));
      }
      if (!"active".equals(String.valueOf(row.get("template_status")))) throw new IllegalArgumentException("Workflow template is not active");
      if (!"published".equals(String.valueOf(row.get("version_status")))) throw new IllegalArgumentException("Workflow template version must be published");
      return new ResolvedTemplate(
          asUuid(row.get("template_id")), asUuid(row.get("version_id")), ((Number) row.get("version_no")).intValue(),
          String.valueOf(row.get("template_code")), String.valueOf(row.get("name")), String.valueOf(row.get("category")),
          stringValue(row.get("description")), readBundle(String.valueOf(row.get("bundle"))));
    });
  }

  public Map<String,Object> agentBlueprint(TemplateBundle bundle, String role) {
    if (bundle == null) return null;
    for (Map<String,Object> agent : bundle.agents()) {
      if (roleOf(role).equals(stringValue(agent.get("role")))) return agent;
    }
    return null;
  }

  private void ensureBuiltInTemplates(UUID org) {
    db.inTenant(org, jdbc -> {
      for (BuiltInDefinition definition : builtInDefinitions()) {
        List<Map<String,Object>> existing = jdbc.queryForList("SELECT id FROM forgecore.fc_workflow_template WHERE organization_id = ? AND template_code = ?", org, definition.code());
        UUID templateId;
        if (existing.isEmpty()) {
          templateId = UUID.randomUUID();
          jdbc.update("INSERT INTO forgecore.fc_workflow_template(id, organization_id, project_id, template_code, name, category, description, scope, status) VALUES (?, ?, NULL, ?, ?, ?, ?, 'built_in', 'active')",
              templateId, org, definition.code(), definition.name(), definition.category(), definition.description());
        } else {
          templateId = asUuid(existing.getFirst().get("id"));
        }
        Integer versions = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_workflow_template_version WHERE organization_id = ? AND template_id = ?", Integer.class, org, templateId);
        if (versions == null || versions == 0) {
          insertVersion(jdbc, org, templateId, 1, bundleForGraph(definition.graph(), definition.description()), "published", null, null);
        }
      }
      return null;
    });
  }

  private UUID insertVersion(JdbcTemplate jdbc, UUID org, UUID templateId, int versionNo, TemplateBundle bundle, String status, UUID user, UUID publisher) {
    UUID id = UUID.randomUUID();
    String bundleJson = write(bundle);
    jdbc.update("INSERT INTO forgecore.fc_workflow_template_version(id, organization_id, template_id, version_no, status, bundle, parameter_schema, requirements, checksum, published_by, published_at, created_by) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?, CASE WHEN ? = 'published' THEN now() ELSE NULL END, ?)",
        id, org, templateId, versionNo, status, bundleJson, write(bundle.parameterSchema()), write(bundle.requirements()), checksum(bundleJson), publisher, status, user);
    return id;
  }

  private Map<String,Object> findTemplate(JdbcTemplate jdbc, UUID org, UUID id) {
    return jdbc.queryForList("SELECT id, project_id, template_code, name, category, description, scope, status FROM forgecore.fc_workflow_template WHERE organization_id = ? AND id = ?", org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow template not found"));
  }

  private Map<String,Object> findVersion(JdbcTemplate jdbc, UUID org, UUID id) {
    return jdbc.queryForList("SELECT id, template_id, version_no, status, bundle::text AS bundle, parameter_schema::text AS parameter_schema, requirements::text AS requirements, checksum, published_by, published_at, created_by, created_at FROM forgecore.fc_workflow_template_version WHERE organization_id = ? AND id = ?", org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow template version not found"));
  }

  private Map<String,Object> versionView(Map<String,Object> raw) {
    Map<String,Object> out = ApiMaps.camel(raw);
    out.put("bundle", readBundle(String.valueOf(raw.get("bundle"))));
    if (raw.containsKey("parameter_schema")) out.put("parameterSchema", readMap(String.valueOf(raw.get("parameter_schema"))));
    if (raw.containsKey("requirements")) out.put("requirements", readList(String.valueOf(raw.get("requirements"))));
    return out;
  }

  private Map<String,Object> legacyListRow(Map<String,Object> raw) {
    Map<String,Object> out = ApiMaps.camel(raw);
    String code = stringValue(raw.get("template_code"));
    if (!blank(code)) out.put("workflowCode", code.toLowerCase(Locale.ROOT).replace('-', '_'));
    return out;
  }

  private TemplateBundle normalizeBundle(TemplateBundle bundle) {
    if (bundle == null || bundle.graph() == null) throw new IllegalArgumentException("Template graph is required");
    List<Map<String,Object>> agents = bundle.agents() == null ? List.of() : new ArrayList<>(bundle.agents());
    if (agents.isEmpty()) agents = agentsForGraph(bundle.graph());
    List<Map<String,Object>> requirements = bundle.requirements() == null ? defaultRequirements() : new ArrayList<>(bundle.requirements());
    Map<String,Object> parameters = bundle.parameterSchema() == null ? defaultParameterSchema() : new LinkedHashMap<>(bundle.parameterSchema());
    Map<String,Object> defaults = bundle.defaults() == null ? Map.of() : new LinkedHashMap<>(bundle.defaults());
    return new TemplateBundle(bundle.graph(), List.copyOf(agents), List.copyOf(requirements), parameters, defaults);
  }

  private TemplateBundle bundleForGraph(WorkflowGraph graph, String description) {
    return new TemplateBundle(graph, agentsForGraph(graph), defaultRequirements(), defaultParameterSchema(), Map.of("description", description == null ? "" : description));
  }

  private List<Map<String,Object>> agentsForGraph(WorkflowGraph graph) {
    Map<String,Map<String,Object>> byRole = new LinkedHashMap<>();
    for (WorkflowNode node : graph.nodes()) {
      if (node.type() != NodeType.AGENT) continue;
      String role = roleOf(node);
      byRole.computeIfAbsent(role, key -> {
        Map<String,Object> agent = new LinkedHashMap<>();
        agent.put("role", key);
        agent.put("name", roleName(key));
        agent.put("prompt", defaultRolePrompt(key));
        agent.put("toolAllowlist", DEFAULT_TOOLS);
        agent.put("executionConfig", Map.of("sandboxMode", "workspace-write"));
        return agent;
      });
    }
    return new ArrayList<>(byRole.values());
  }

  private static List<Map<String,Object>> defaultRequirements() {
    return List.of(
        Map.of("key", "cli", "label", "Agent CLI", "hint", "准备 Codex CLI 或 DeepSeek Harness CLI", "required", true),
        Map.of("key", "credential", "label", "模型与 Git 凭据", "hint", "在项目中绑定或由执行环境提供 SecretRef", "required", true),
        Map.of("key", "sandbox", "label", "隔离执行环境", "hint", "生产环境使用受控 Runner/容器沙箱", "required", true));
  }

  private static Map<String,Object> defaultParameterSchema() {
    Map<String,Object> schema = new LinkedHashMap<>();
    schema.put("cliKind", Map.of("type", "string", "enum", List.of("codex", "deepseek-harness"), "default", "codex", "required", true));
    schema.put("model", Map.of("type", "string", "required", false));
    schema.put("workflowCode", Map.of("type", "string", "required", false));
    schema.put("name", Map.of("type", "string", "required", false));
    return schema;
  }

  private List<ValidationIssue> validateBundle(TemplateBundle bundle) {
    List<ValidationIssue> issues = new ArrayList<>();
    if (bundle == null || bundle.graph() == null) {
      issues.add(new ValidationIssue("EMPTY_TEMPLATE_GRAPH", "Template graph is required", ValidationIssue.Severity.ERROR));
      return issues;
    }
    WorkflowGraph validationGraph = new WorkflowGraph(bundle.graph().nodes().stream().map(node -> node.type() == NodeType.AGENT && node.agentVersionId() == null ? new WorkflowNode(node.key(), node.type(), new UUID(0L, 0L), node.timeoutSeconds(), node.maxTokens(), node.config(), node.name(), node.x(), node.y()) : node).toList(), bundle.graph().edges());
    ValidationReport report = WorkflowGraphValidator.validate(validationGraph);
    issues.addAll(report.errors());
    issues.addAll(report.warnings());
    Set<String> roles = new LinkedHashSet<>();
    for (Map<String,Object> agent : bundle.agents()) {
      String role = roleOf(stringValue(agent.get("role")));
      if (blank(role)) issues.add(new ValidationIssue("EMPTY_AGENT_ROLE", "Agent blueprint role is required", ValidationIssue.Severity.ERROR));
      else roles.add(role);
      for (String tool : stringList(agent.get("toolAllowlist"))) {
        if (blank(tool)) issues.add(new ValidationIssue("EMPTY_TOOL", "Agent blueprint contains an empty tool", ValidationIssue.Severity.ERROR));
      }
    }
    for (WorkflowNode node : bundle.graph().nodes()) {
      if (node.type() == NodeType.AGENT && !roles.contains(roleOf(node))) {
        issues.add(new ValidationIssue("AGENT_BLUEPRINT_MISSING", "Agent node " + node.key() + " requires a blueprint for role " + roleOf(node), ValidationIssue.Severity.ERROR));
      }
    }
    return issues;
  }

  public static List<BuiltInDefinition> builtInDefinitions() {
    List<BuiltInDefinition> out = new ArrayList<>();
    for (String[] item : List.of(
        new String[]{"SOP-01", "product_delivery", "产品研发完整流程", "从需求分析、方案设计、开发、质量门禁到发布审批"},
        new String[]{"SOP-02", "feature_iteration", "功能迭代流程", "面向已有产品的需求迭代与回归验证"},
        new String[]{"SOP-03", "bugfix", "缺陷修复流程", "面向真实缺陷的定位、修复、测试和交付"},
        new String[]{"SOP-04", "maintenance", "维护重构流程", "面向技术债、依赖升级和结构性重构"})) {
      out.add(new BuiltInDefinition(item[0], item[1], item[2], item[3], standardGraph()));
    }
    out.add(new BuiltInDefinition("LOCAL-01", "product_delivery", "AI 本地交付流程",
        "通过真实 Codex CLI / DeepSeek Harness CLI 完成需求分析、编码实现、测试验证和本地 Git 提交", localDeliveryGraph()));
    return out;
  }

  private static WorkflowGraph standardGraph() {
    List<WorkflowNode> nodes = List.of(
        new WorkflowNode("start", NodeType.START, null, 30, null, Map.of("role", "control"), "开始", 80.0, 180.0),
        new WorkflowNode("analyze", NodeType.AGENT, null, 900, 20000L, Map.of("role", "analysis", "requiresAgentBinding", true, "outputArtifactType", "requirement_prd", "artifactKey", "prd.main", "artifactName", "需求分析 PRD"), "需求分析", 340.0, 180.0),
        new WorkflowNode("design", NodeType.AGENT, null, 900, 20000L, Map.of("role", "design", "requiresAgentBinding", true), "方案设计", 600.0, 180.0),
        new WorkflowNode("gate", NodeType.HUMAN_GATE, null, 60, null, Map.of("approvalCode", "G04", "approvalType", "architecture"), "架构评审", 860.0, 180.0),
        new WorkflowNode("implement", NodeType.AGENT, null, 1800, 40000L, Map.of("role", "implementation", "requiresAgentBinding", true), "编码实现", 1120.0, 180.0),
        new WorkflowNode("quality", NodeType.QUALITY_GATE, null, 300, null, Map.of("checkCode", "quality-gate"), "质量门禁", 1380.0, 180.0),
        new WorkflowNode("end", NodeType.END, null, 30, null, Map.of("role", "control"), "完成", 1640.0, 180.0));
    List<WorkflowEdge> edges = List.of(
        new WorkflowEdge("start", "analyze", null, "edge-start-analyze", null),
        new WorkflowEdge("analyze", "design", null, "edge-analyze-design", null),
        new WorkflowEdge("design", "gate", null, "edge-design-gate", null),
        new WorkflowEdge("gate", "implement", null, "edge-gate-implement", null),
        new WorkflowEdge("implement", "quality", null, "edge-implement-quality", null),
        new WorkflowEdge("quality", "end", null, "edge-quality-end", null));
    return new WorkflowGraph(nodes, edges);
  }

  private static WorkflowGraph localDeliveryGraph() {
    List<WorkflowNode> nodes = List.of(
        new WorkflowNode("start", NodeType.START, null, 30, null, Map.of("role", "control"), "开始", 80.0, 180.0),
        new WorkflowNode("analyze", NodeType.AGENT, null, 600, 20000L, Map.of("role", "analysis", "outputArtifactType", "requirement_prd", "artifactKey", "prd.main", "artifactName", "需求分析 PRD", "networkAccess", true), "需求分析", 360.0, 180.0),
        new WorkflowNode("implement", NodeType.AGENT, null, 2400, 60000L, Map.of("role", "implementation", "networkAccess", true), "编码实现", 640.0, 180.0),
        new WorkflowNode("verify", NodeType.TEST, null, 600, null, Map.of("role", "test", "command", "npm test", "checkCode", "unit-tests"), "运行测试", 920.0, 180.0),
        new WorkflowNode("end", NodeType.END, null, 30, null, Map.of("role", "control"), "完成", 1200.0, 180.0));
    List<WorkflowEdge> edges = List.of(
        new WorkflowEdge("start", "analyze", null, "edge-start-analyze", null),
        new WorkflowEdge("analyze", "implement", null, "edge-analyze-implement", null),
        new WorkflowEdge("implement", "verify", null, "edge-implement-verify", null),
        new WorkflowEdge("verify", "end", null, "edge-verify-end", null));
    return new WorkflowGraph(nodes, edges);
  }

  private void requireProject(JdbcTemplate jdbc, UUID org, UUID projectId) {
    Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, projectId);
    if (count == null || count == 0) throw new IllegalArgumentException("Project not found");
  }

  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID user, String action, String type, UUID id) {
    jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, ?, 'user', ?, ?, ?, ?, '{}'::jsonb)", org, project, user, action, type, id);
  }

  private WorkflowGraph readGraph(String value) {
    try { return json.readValue(value, WorkflowGraph.class); }
    catch (Exception ex) { throw new IllegalArgumentException("Invalid workflow graph", ex); }
  }

  private TemplateBundle readBundle(String value) {
    try { return json.readValue(value == null || value.isBlank() ? "{}" : value, BUNDLE); }
    catch (Exception ex) { throw new IllegalArgumentException("Invalid workflow template bundle", ex); }
  }

  private Map<String,Object> readMap(String value) {
    try { return json.readValue(value == null || value.isBlank() ? "{}" : value, MAP); }
    catch (Exception ex) { return Map.of(); }
  }

  private List<Object> readList(String value) {
    try { return json.readValue(value == null || value.isBlank() ? "[]" : value, new TypeReference<List<Object>>() {}); }
    catch (Exception ex) { return List.of(); }
  }

  private String write(Object value) {
    try { return json.writeValueAsString(value == null ? Map.of() : value); }
    catch (Exception ex) { throw new IllegalArgumentException(ex); }
  }

  private static String checksum(String value) {
    try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
    catch (Exception ex) { throw new IllegalStateException(ex); }
  }

  private static void addIssue(List<Map<String,Object>> issues, String code, String message) {
    Map<String,Object> item = new LinkedHashMap<>();
    item.put("code", code);
    item.put("message", message);
    issues.add(item);
  }

  private static String roleOf(WorkflowNode node) {
    return roleOf(stringValue(node.config().get("role") == null ? node.key() : node.config().get("role")));
  }

  private static String roleOf(String value) {
    return blank(value) ? "implementation" : value.trim().toLowerCase(Locale.ROOT);
  }

  private static String roleName(String role) {
    return switch (role) {
      case "analysis" -> "需求分析 Agent";
      case "design" -> "方案设计 Agent";
      case "implementation", "developer" -> "编码实现 Agent";
      case "review", "reviewer" -> "代码评审 Agent";
      case "testing", "tester", "test" -> "测试验证 Agent";
      default -> "交付 Agent";
    };
  }

  private static String defaultRolePrompt(String role) {
    return switch (role) {
      case "analysis" -> "你是产品与需求分析 Agent。结合对话和需求输入澄清目标、用户故事、验收标准与风险。只输出可解析 JSON：{\"prdMarkdown\":\"...\",\"userStories\":[...],\"acceptanceCriteria\":[...],\"openQuestions\":[...]}。不要修改代码文件。";
      case "design" -> "你是架构与方案设计 Agent。基于需求输出可执行的模块划分、数据模型、接口和验证计划，优先保持方案简单可落地。";
      case "implementation", "developer" -> "你是全栈开发 Agent。你必须在当前 Git 仓库中真实实现需求：创建或修改源文件、README、依赖配置和自动化测试。完成前运行测试或构建验证，确保项目可以直接运行。不要只返回计划或示例代码。";
      case "review", "reviewer" -> "你是独立代码评审 Agent。检查当前仓库变更的正确性、可运行性和验收标准，给出明确结论与需要修复的问题。";
      case "testing", "tester", "test" -> "你是测试验证 Agent。执行项目自动化测试并报告真实结果，不得伪造通过。";
      default -> "你是 ForgeCore 软件交付 Agent。根据需求上下文完成当前节点目标，并以可验证的结果结束。";
    };
  }

  private static List<String> stringList(Object value) {
    if (!(value instanceof List<?> list)) return List.of();
    List<String> out = new ArrayList<>();
    for (Object item : list) if (item != null) out.add(String.valueOf(item));
    return out;
  }

  private static String normalizeCliKind(String value) {
    if (blank(value)) return "codex";
    String normalized = value.trim().toLowerCase(Locale.ROOT);
    if ("dsh".equals(normalized) || "deepseek_harness".equals(normalized) || "deepseek".equals(normalized)) return "deepseek-harness";
    return normalized;
  }

  private static UUID asUuid(Object value) { return value instanceof UUID id ? id : null; }
  private static String stringValue(Object value) { return value == null ? null : String.valueOf(value); }
  private static boolean blank(String value) { return value == null || value.isBlank(); }

  public record BuiltInDefinition(String code, String category, String name, String description, WorkflowGraph graph) {}
  public record TemplateBundle(WorkflowGraph graph, List<Map<String,Object>> agents, List<Map<String,Object>> requirements, Map<String,Object> parameterSchema, Map<String,Object> defaults) {}
  public record CreateTemplateRequest(UUID projectId, String templateCode, String name, String category, String description, String scope, TemplateBundle bundle) {}
  public record TemplateVersionRequest(TemplateBundle bundle) {}
  public record SaveAsTemplateRequest(String templateCode, String name, String category, String description, Boolean publish) {}
  public record ImportTemplateRequest(String templateCode, String name, String category, String description, String scope, UUID projectId, TemplateBundle bundle, Boolean publish) {}
  public record ResolvedTemplate(UUID templateId, UUID versionId, int versionNo, String templateCode, String name, String category, String description, TemplateBundle bundle) {}
}




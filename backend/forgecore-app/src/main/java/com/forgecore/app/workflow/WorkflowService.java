package com.forgecore.app.workflow;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.common.ApiMaps;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.domain.workflow.NodeType;
import com.forgecore.domain.workflow.ValidationReport;
import com.forgecore.domain.workflow.WorkflowEdge;
import com.forgecore.domain.workflow.WorkflowGraph;
import com.forgecore.domain.workflow.WorkflowGraphValidator;
import com.forgecore.domain.workflow.WorkflowNode;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class WorkflowService {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private final TenantDatabase db;
  private final ObjectMapper json;

  public WorkflowService(TenantDatabase db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  public List<Map<String,Object>> list(UUID org) {
    return listVisible(org, null, true);
  }

  public List<Map<String,Object>> listVisible(UUID org, UUID userId, boolean admin) {
    return db.inTenant(org, jdbc -> ApiMaps.camel(jdbc.queryForList(
        "SELECT w.id, w.workflow_code, w.name, w.category, w.status, w.project_id, w.created_at FROM forgecore.fc_workflow_definition w WHERE w.organization_id = ? AND (? OR w.project_id IS NULL OR EXISTS (SELECT 1 FROM forgecore.fc_project_member m WHERE m.organization_id = w.organization_id AND m.project_id = w.project_id AND m.user_id = ?)) ORDER BY w.created_at DESC",
        org, admin, userId)));
  }

  public List<Map<String,Object>> templates() {
    return List.of(
        template("SOP-01", "product_delivery", "产品研发完整流程", "从需求分析、方案设计、开发、质量门禁到发布审批"),
        template("SOP-02", "feature_iteration", "功能迭代流程", "面向已有产品的需求迭代与回归验证"),
        template("SOP-03", "bugfix", "缺陷修复流程", "面向真实缺陷的定位、修复、测试和交付"),
        template("SOP-04", "maintenance", "维护重构流程", "面向技术债、依赖升级和结构性重构"),
        localDeliveryTemplate());
  }

  private Map<String,Object> template(String code, String category, String name, String description) {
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
    Map<String,Object> out = new LinkedHashMap<>();
    out.put("templateCode", code);
    out.put("workflowCode", code.toLowerCase(Locale.ROOT).replace('-', '_'));
    out.put("name", name);
    out.put("category", category);
    out.put("description", description);
    out.put("spec", new WorkflowGraph(nodes, edges));
    return out;
  }

  private Map<String,Object> localDeliveryTemplate() {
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
    Map<String,Object> out = new LinkedHashMap<>();
    out.put("templateCode", "LOCAL-01");
    out.put("workflowCode", "local_delivery");
    out.put("name", "AI 本地交付流程");
    out.put("category", "product_delivery");
    out.put("description", "通过真实 Codex CLI / DeepSeek Harness CLI 完成需求分析、编码实现、测试验证和本地 Git 提交");
    out.put("spec", new WorkflowGraph(nodes, edges));
    return out;
  }

  public Map<String,Object> create(UUID org, UUID user, CreateWorkflow request) {
    if (request == null || blank(request.workflowCode()) || blank(request.name())) throw new IllegalArgumentException("workflowCode and name are required");
    if (!Set.of("product_delivery","feature_iteration","bugfix","refactor","maintenance","custom").contains(request.category())) throw new IllegalArgumentException("Unsupported workflow category");
    return db.inTenant(org, jdbc -> {
      if (request.projectId() != null) requireProject(jdbc, org, request.projectId());
      UUID id = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_workflow_definition(id, organization_id, project_id, workflow_code, name, category, description, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 'active', ?)",
          id, org, request.projectId(), request.workflowCode(), request.name(), request.category(), request.description(), user);
      audit(jdbc, org, request.projectId(), user, "workflow.created", id);
      return ApiMaps.camel(findWorkflow(jdbc, org, id));
    });
  }

  public List<Map<String,Object>> versions(UUID org, UUID workflowId) {
    return db.inTenant(org, jdbc -> {
      findWorkflow(jdbc, org, workflowId);
      return ApiMaps.camel(jdbc.queryForList("SELECT id, version_no, spec_schema_version, checksum, status, published_at, created_at FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ? ORDER BY version_no DESC", org, workflowId));
    });
  }

  public Map<String,Object> createVersion(UUID org, UUID user, UUID workflowId, VersionRequest request) {
    if (request == null || request.spec() == null) throw new IllegalArgumentException("spec is required");
    return db.inTenant(org, jdbc -> {
      Map<String,Object> workflow = findWorkflow(jdbc, org, workflowId);
      int next = jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ?", Integer.class, org, workflowId);
      UUID id = UUID.randomUUID();
      String graphJson = write(request.spec());
      String schemaVersion = blank(request.specSchemaVersion()) ? "2.0" : request.specSchemaVersion();
      String graphChecksum = checksum(graphJson);
      Integer duplicateChecksum = jdbc.queryForObject(
          "SELECT count(*) FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ? AND checksum = ?",
          Integer.class, org, workflowId, graphChecksum);
      String storedChecksum = duplicateChecksum != null && duplicateChecksum > 0
          ? "v" + next + "-" + graphChecksum
          : graphChecksum;
      jdbc.update("INSERT INTO forgecore.fc_workflow_version(id, organization_id, workflow_id, version_no, spec_schema_version, spec_json, checksum, status, created_by) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, 'draft', ?)",
          id, org, workflowId, next, schemaVersion, graphJson, storedChecksum, user);
      for (WorkflowNode node : request.spec().nodes()) {
        Map<String,Object> config = node.config() == null ? Map.of() : node.config();
        Map<String,Object> retry = mapValue(config.get("retryPolicy"));
        if (retry.isEmpty()) retry = Map.of("maximumAttempts", 1);
        Map<String,Object> outputSchema = mapValue(config.get("outputSchema"));
        Map<String,Object> budget = node.maxTokens() == null ? Map.of() : Map.of("maxTokens", node.maxTokens());
        jdbc.update("INSERT INTO forgecore.fc_workflow_node(id, organization_id, workflow_version_id, node_key, node_type, name, agent_version_id, config, input_mapping, output_schema, retry_policy, timeout_seconds, budget_config, position_x, position_y) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, '{}'::jsonb, ?::jsonb, ?::jsonb, ?, ?::jsonb, ?, ?)",
            UUID.randomUUID(), org, id, node.key(), node.type().name().toLowerCase(Locale.ROOT), node.displayName(), node.agentVersionId(), write(config), write(outputSchema), write(retry), node.timeoutSeconds() == null ? 900 : node.timeoutSeconds(), write(budget), node.x(), node.y());
      }
      int order = 0;
      for (WorkflowEdge edge : request.spec().edges()) {
        boolean conditional = edge.condition() != null && !edge.condition().isBlank();
        String edgeKey = edge.id() == null || edge.id().isBlank() ? edge.fromKey() + "->" + edge.toKey() + "-" + order : edge.id();
        Map<String,Object> condition = new LinkedHashMap<>();
        if (conditional) condition.put("expression", edge.condition());
        if (edge.label() != null && !edge.label().isBlank()) condition.put("label", edge.label());
        jdbc.update("INSERT INTO forgecore.fc_workflow_edge(id, organization_id, workflow_version_id, edge_key, from_node_key, to_node_key, edge_type, condition_expr, sort_order) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)",
            UUID.randomUUID(), org, id, edgeKey, edge.fromKey(), edge.toKey(), conditional ? "condition" : "sequence", write(condition), ++order);
      }
      audit(jdbc, org, asUuid(workflow.get("project_id")), user, "workflow.version.created", id);
      return ApiMaps.camel(version(jdbc, org, id));
    });
  }

  public Map<String,Object> getVersion(UUID org, UUID versionId) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> row = jdbc.queryForList("SELECT id, workflow_id, version_no, spec_schema_version, checksum, status, published_at, created_at, spec_json::text AS spec_json FROM forgecore.fc_workflow_version WHERE organization_id = ? AND id = ?", org, versionId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow version not found"));
      Map<String,Object> result = ApiMaps.camel(row);
      Object spec = result.remove("specJson");
      result.put("spec", readGraph(String.valueOf(spec)));
      return result;
    });
  }

  public Map<String,Object> diff(UUID org, UUID workflowId, UUID fromVersionId, UUID toVersionId) {
    return db.inTenant(org, jdbc -> {
      WorkflowGraph from = graph(jdbc, org, workflowId, fromVersionId);
      WorkflowGraph to = graph(jdbc, org, workflowId, toVersionId);
      String fromChecksum = jdbc.queryForObject("SELECT checksum FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ? AND id = ?", String.class, org, workflowId, fromVersionId);
      String toChecksum = jdbc.queryForObject("SELECT checksum FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ? AND id = ?", String.class, org, workflowId, toVersionId);
      Map<String,Object> out = new LinkedHashMap<>();
      out.put("workflowId", workflowId);
      out.put("fromVersionId", fromVersionId);
      out.put("toVersionId", toVersionId);
      out.put("changed", !Objects.equals(fromChecksum, toChecksum));
      out.put("fromChecksum", fromChecksum);
      out.put("toChecksum", toChecksum);
      out.put("fromNodeCount", from.nodes().size());
      out.put("toNodeCount", to.nodes().size());
      out.put("fromEdgeCount", from.edges().size());
      out.put("toEdgeCount", to.edges().size());
      return out;
    });
  }

  public Map<String,Object> rollback(UUID org, UUID user, UUID workflowId, UUID versionId) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> row = jdbc.queryForList("SELECT status, spec_schema_version, spec_json::text AS spec_json FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ? AND id = ?", org, workflowId, versionId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow version not found"));
      if (!"published".equals(String.valueOf(row.get("status")))) throw new IllegalArgumentException("Only published workflow versions can be rolled back");
      WorkflowGraph graph = readGraph(String.valueOf(row.get("spec_json")));
      return createVersion(org, user, workflowId, new VersionRequest(String.valueOf(row.get("spec_schema_version")), graph));
    });
  }

  private WorkflowGraph graph(JdbcTemplate jdbc, UUID org, UUID workflowId, UUID versionId) {
    String spec = jdbc.query("SELECT spec_json::text FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ? AND id = ?", (rs, row) -> rs.getString(1), org, workflowId, versionId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow version not found"));
    return readGraph(spec);
  }

  public Map<String,Object> instantiateTemplate(UUID org, UUID user, InstantiateTemplate request) {
    if (request == null || request.projectId() == null) throw new IllegalArgumentException("projectId is required");
    String templateCode = blank(request.templateCode()) ? "LOCAL-01" : request.templateCode().trim().toUpperCase(Locale.ROOT);
    Map<String,Object> template = templates().stream().filter(item -> templateCode.equals(String.valueOf(item.get("templateCode")))).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Workflow template not found: " + templateCode));
    requireProjectById(org, request.projectId());
    ensureDefaultTools(org);
    WorkflowGraph source = (WorkflowGraph) template.get("spec");
    String workflowCode = blank(request.workflowCode()) ? String.valueOf(template.get("workflowCode")) + "_" + UUID.randomUUID().toString().substring(0, 4) : request.workflowCode().trim();
    String name = blank(request.name()) ? String.valueOf(template.get("name")) : request.name().trim();
    String executorKind = normalizeCliKind(blank(request.executorKind()) ? "codex" : request.executorKind());
    Map<String,Object> workflow = create(org, user, new CreateWorkflow(request.projectId(), workflowCode, name, String.valueOf(template.get("category")), String.valueOf(template.get("description"))));
    UUID workflowId = asUuid(workflow.get("id"));
    String model = blank(request.model()) ? null : request.model().trim();
    int index = 0;
    List<WorkflowNode> boundNodes = new ArrayList<>();
    for (WorkflowNode node : source.nodes()) {
      UUID agentVersionId = node.agentVersionId();
      if (node.type() == NodeType.AGENT) {
        String role = blank(stringValue(node.config().get("role"))) ? node.key() : stringValue(node.config().get("role"));
        agentVersionId = ensureTemplateAgentVersion(org, user, request.projectId(), workflowCode, role, executorKind, model);
      }
      double x = node.x() == null ? 80.0 + index * 280.0 : node.x();
      double y = node.y() == null ? 180.0 : node.y();
      boundNodes.add(new WorkflowNode(node.key(), node.type(), agentVersionId, node.timeoutSeconds(), node.maxTokens(), node.config(), node.displayName(), x, y));
      index++;
    }
    WorkflowGraph bound = new WorkflowGraph(boundNodes, source.edges());
    Map<String,Object> version = createVersion(org, user, workflowId, new VersionRequest("2.0", bound));
    UUID versionId = asUuid(version.get("id"));
    Map<String,Object> published = publish(org, user, versionId);
    Map<String,Object> result = new LinkedHashMap<>();
    result.put("workflow", workflow);
    result.put("version", published);
    result.put("spec", bound);
    return result;
  }

  private UUID ensureTemplateAgentVersion(UUID org, UUID user, UUID projectId, String workflowCode, String role, String executorKind, String model) {
    String normalizedRole = role == null ? "developer" : role.trim().toLowerCase(Locale.ROOT);
    String agentCode = truncate(workflowCode + "_" + normalizedRole, 100);
    String roleName = switch (normalizedRole) {
      case "analysis" -> "需求分析 Agent";
      case "design" -> "方案设计 Agent";
      case "implementation", "developer" -> "编码实现 Agent";
      case "review", "reviewer" -> "代码评审 Agent";
      case "testing", "tester", "test" -> "测试验证 Agent";
      default -> "交付 Agent";
    };
    return db.inTenant(org, jdbc -> {
      UUID agentId = jdbc.query("SELECT id FROM forgecore.fc_agent_definition WHERE organization_id = ? AND agent_code = ?", (rs, row) -> rs.getObject(1, UUID.class), org, agentCode).stream().findFirst().orElse(null);
      if (agentId == null) {
        agentId = UUID.randomUUID();
        jdbc.update("INSERT INTO forgecore.fc_agent_definition(id, organization_id, project_id, agent_code, name, role_type, description, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 'active', ?)",
            agentId, org, projectId, agentCode, roleName, normalizedRole, "由工作流模板创建的真实 CLI Agent", user);
      }
      Map<String,Object> executionConfig = new LinkedHashMap<>();
      executionConfig.put("cliKind", executorKind);
      executionConfig.put("sandboxMode", "workspace-write");
      if (!blank(model)) executionConfig.put("model", model);
      String configJson = write(executionConfig);
      String prompt = rolePrompt(normalizedRole);
      String toolsJson = write(List.of("git","file","shell","test","artifact"));
      List<Map<String,Object>> existing = jdbc.queryForList("SELECT id, status, execution_config::text AS execution_config FROM forgecore.fc_agent_version WHERE organization_id = ? AND agent_id = ? ORDER BY version_no DESC", org, agentId);
      if (!existing.isEmpty()) {
        Map<String,Object> latest = existing.getFirst();
        Map<String,Object> saved = readMap(String.valueOf(latest.getOrDefault("execution_config", "{}")));
        boolean sameCli = executorKind.equals(normalizeCliKind(stringValue(saved.get("cliKind"))));
        boolean sameModel = blank(model) || model.equals(stringValue(saved.get("model")));
        if ("published".equals(String.valueOf(latest.get("status"))) && sameCli && sameModel) return (UUID) latest.get("id");
      }
      int next = existing.size() + 1;
      UUID versionId = UUID.randomUUID();
      String checksumValue = checksum(configJson + "|" + prompt + "|{}|{}|" + toolsJson + "|" + UUID.randomUUID());
      jdbc.update("INSERT INTO forgecore.fc_agent_version(id, organization_id, agent_id, version_no, executor_type, system_prompt, input_schema, output_schema, tool_allowlist, knowledge_scope, execution_config, budget_config, checksum, status, created_by) VALUES (?, ?, ?, ?, 'cli', ?, '{}'::jsonb, '{}'::jsonb, ?::jsonb, '{}'::jsonb, ?::jsonb, '{}'::jsonb, ?, 'draft', ?)",
          versionId, org, agentId, next, prompt, toolsJson, configJson, checksumValue, user);
      jdbc.update("UPDATE forgecore.fc_agent_version SET status = 'published' WHERE organization_id = ? AND id = ?", org, versionId);
      return versionId;
    });
  }

  private String rolePrompt(String role) {
    return switch (role) {
      case "analysis" -> "你是产品与需求分析 Agent。结合对话和需求输入澄清目标、用户故事、验收标准与风险。只输出可解析 JSON：{\"prdMarkdown\":\"...\",\"userStories\":[...],\"acceptanceCriteria\":[...],\"openQuestions\":[...]}。不要修改代码文件。";
      case "design" -> "你是架构与方案设计 Agent。基于需求输出可执行的模块划分、数据模型、接口和验证计划，优先保持方案简单可落地。";
      case "implementation", "developer" -> "你是全栈开发 Agent。你必须在当前 Git 仓库中真实实现需求：创建或修改源文件、README、依赖配置和自动化测试。完成前运行测试或构建验证，确保项目可以直接运行。不要只返回计划或示例代码。";
      case "review", "reviewer" -> "你是独立代码评审 Agent。检查当前仓库变更的正确性、可运行性和验收标准，给出明确结论与需要修复的问题。";
      case "testing", "tester", "test" -> "你是测试验证 Agent。执行项目自动化测试并报告真实结果，不得伪造通过。";
      default -> "你是 ForgeCore 软件交付 Agent。根据需求上下文完成当前节点目标，并以可验证的结果结束。";
    };
  }

  private void requireProjectById(UUID org, UUID projectId) {
    db.inTenant(org, jdbc -> {
      requireProject(jdbc, org, projectId);
      return null;
    });
  }

  private void ensureDefaultTools(UUID org) {
    db.inTenant(org, jdbc -> {
      Object[][] tools = {
          {"git", "Git CLI", "git", "Git workspace operations"},
          {"file", "File Tool", "file", "File read and write operations"},
          {"shell", "Shell Tool", "shell", "Shell command execution"},
          {"test", "Test Runner", "test", "Run project tests and record evidence"},
          {"artifact", "Artifact Tool", "artifact", "Create structured delivery artifacts"}
      };
      for (Object[] tool : tools) {
        jdbc.update(
            "INSERT INTO forgecore.fc_tool_definition(id, organization_id, tool_code, name, tool_type, description, status) "
                + "VALUES (?, ?, ?, ?, ?, ?, 'active') ON CONFLICT (organization_id, tool_code) DO NOTHING",
            UUID.randomUUID(), org, tool[0], tool[1], tool[2], tool[3]);
      }
      return null;
    });
  }

  public ValidationReport validate(UUID org, UUID versionId) {
    return db.inTenant(org, jdbc -> validateInternal(jdbc, org, versionId));
  }

  private ValidationReport validateInternal(JdbcTemplate jdbc, UUID org, UUID versionId) {
    String spec = jdbc.query("SELECT spec_json::text FROM forgecore.fc_workflow_version WHERE organization_id = ? AND id = ?", (rs, row) -> rs.getString(1), org, versionId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow version not found"));
    return WorkflowGraphValidator.validate(readGraph(spec));
  }

  public Map<String,Object> publish(UUID org, UUID user, UUID versionId) {
    return db.inTenant(org, jdbc -> {
      ValidationReport report = validateInternal(jdbc, org, versionId);
      if (!report.valid()) throw new IllegalArgumentException("SOP validation failed: " + report.errors());
      int updated = jdbc.update("UPDATE forgecore.fc_workflow_version SET status = 'published', published_by = ?, published_at = now() WHERE organization_id = ? AND id = ? AND status = 'draft'", user, org, versionId);
      if (updated == 0) throw new IllegalArgumentException("Workflow version is not a draft");
      UUID projectId = jdbc.query("SELECT w.project_id FROM forgecore.fc_workflow_version v JOIN forgecore.fc_workflow_definition w ON w.id = v.workflow_id AND w.organization_id = v.organization_id WHERE v.organization_id = ? AND v.id = ?", (rs, row) -> rs.getObject(1, UUID.class), org, versionId).stream().findFirst().orElse(null);
      audit(jdbc, org, projectId, user, "workflow.version.published", versionId);
      return ApiMaps.camel(version(jdbc, org, versionId));
    });
  }

  private void requireProject(JdbcTemplate jdbc, UUID org, UUID projectId) {
    Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, projectId);
    if (count == null || count == 0) throw new IllegalArgumentException("Project not found");
  }

  private Map<String,Object> findWorkflow(JdbcTemplate jdbc, UUID org, UUID id) {
    return jdbc.queryForList("SELECT id, workflow_code, name, category, status, project_id, created_at FROM forgecore.fc_workflow_definition WHERE organization_id = ? AND id = ?", org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow not found"));
  }

  private Map<String,Object> version(JdbcTemplate jdbc, UUID org, UUID id) {
    return jdbc.queryForList("SELECT id, version_no, spec_schema_version, checksum, status, published_at, created_at FROM forgecore.fc_workflow_version WHERE organization_id = ? AND id = ?", org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow version not found"));
  }

  private WorkflowGraph readGraph(String spec) {
    try { return json.readValue(spec, WorkflowGraph.class); }
    catch (Exception ex) { throw new IllegalArgumentException("Invalid SOP graph", ex); }
  }

  private Map<String,Object> readMap(String value) {
    try { return json.readValue(value == null || value.isBlank() ? "{}" : value, MAP); }
    catch (Exception ex) { return Map.of(); }
  }

  @SuppressWarnings("unchecked")
  private static Map<String,Object> mapValue(Object value) {
    return value instanceof Map<?,?> m ? (Map<String,Object>) m : Map.of();
  }

  private static String stringValue(Object value) { return value == null ? null : String.valueOf(value); }
  private static String truncate(String value, int limit) { return value == null ? null : value.length() <= limit ? value : value.substring(0, limit); }
  private static UUID asUuid(Object value) { return value instanceof UUID id ? id : null; }
  private static boolean blank(String value) { return value == null || value.isBlank(); }

  private static String normalizeCliKind(String value) {
    String normalized = value == null ? "codex" : value.trim().toLowerCase(Locale.ROOT);
    if ("dsh".equals(normalized) || "deepseek_harness".equals(normalized) || "deepseek".equals(normalized)) return "deepseek-harness";
    return normalized;
  }

  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID user, String action, UUID id) {
    jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, ?, 'user', ?, ?, 'workflow_version', ?, '{}'::jsonb)", org, project, user, action, id);
  }

  private String write(Object value) {
    try { return json.writeValueAsString(value); }
    catch (Exception ex) { throw new IllegalArgumentException(ex); }
  }

  private static String checksum(String value) {
    try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
    catch (Exception ex) { throw new IllegalStateException(ex); }
  }

  public record CreateWorkflow(UUID projectId, String workflowCode, String name, String category, String description) {}
  public record VersionRequest(String specSchemaVersion, WorkflowGraph spec) {}
  public record InstantiateTemplate(UUID projectId, String templateCode, String workflowCode, String name, String executorKind, String model) {}
}

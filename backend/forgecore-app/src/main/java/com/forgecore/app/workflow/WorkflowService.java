package com.forgecore.app.workflow;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.common.ApiMaps;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.domain.workflow.*;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class WorkflowService {
  private final TenantDatabase db; private final ObjectMapper json;
  public WorkflowService(TenantDatabase db, ObjectMapper json) { this.db = db; this.json = json; }
  public List<Map<String,Object>> list(UUID org) { return listVisible(org, null, true); }
  public List<Map<String,Object>> listVisible(UUID org, UUID userId, boolean admin) {
    return db.inTenant(org, jdbc -> ApiMaps.camel(jdbc.queryForList("SELECT w.id, w.workflow_code, w.name, w.category, w.status, w.project_id, w.created_at FROM forgecore.fc_workflow_definition w WHERE w.organization_id = ? AND (? OR w.project_id IS NULL OR EXISTS (SELECT 1 FROM forgecore.fc_project_member m WHERE m.organization_id = w.organization_id AND m.project_id = w.project_id AND m.user_id = ?)) ORDER BY w.created_at DESC", org, admin, userId)));
  }
  public List<Map<String,Object>> templates() { return List.of(template("SOP-01","product_delivery","产品研发完整流程","从需求分析、方案设计、开发、质量门禁到发布审批"), template("SOP-02","feature_iteration","功能迭代流程","面向已有产品的需求迭代与回归验证"), template("SOP-03","bugfix","缺陷修复流程","面向真实缺陷的定位、修复、测试和交付"), template("SOP-04","maintenance","维护重构流程","面向技术债、依赖升级和结构性重构")); }
  private Map<String,Object> template(String code, String category, String name, String description) { List<WorkflowNode> nodes = List.of(new WorkflowNode("start", NodeType.START, null, 30, null, Map.of()), new WorkflowNode("analyze", NodeType.AGENT, null, 900, 20000L, Map.of("role", "analysis", "requiresAgentBinding", true)), new WorkflowNode("design", NodeType.AGENT, null, 900, 20000L, Map.of("role", "design", "requiresAgentBinding", true)), new WorkflowNode("gate", NodeType.HUMAN_GATE, null, 60, null, Map.of("approvalCode", "G04", "approvalType", "architecture")), new WorkflowNode("implement", NodeType.AGENT, null, 1800, 40000L, Map.of("role", "implementation", "requiresAgentBinding", true)), new WorkflowNode("quality", NodeType.QUALITY_GATE, null, 120, null, Map.of()), new WorkflowNode("end", NodeType.END, null, 30, null, Map.of())); List<WorkflowEdge> edges = List.of(new WorkflowEdge("start","analyze",null), new WorkflowEdge("analyze","design",null), new WorkflowEdge("design","gate",null), new WorkflowEdge("gate","implement",null), new WorkflowEdge("implement","quality",null), new WorkflowEdge("quality","end",null)); Map<String,Object> out = new LinkedHashMap<>(); out.put("templateCode", code); out.put("workflowCode", code.toLowerCase(Locale.ROOT).replace('-', '_')); out.put("name", name); out.put("category", category); out.put("description", description); out.put("spec", new WorkflowGraph(nodes, edges)); return out; }
  public Map<String,Object> create(UUID org, UUID user, CreateWorkflow request) {
    if (request == null || blank(request.workflowCode()) || blank(request.name())) throw new IllegalArgumentException("workflowCode and name are required");
    if (!Set.of("product_delivery","feature_iteration","bugfix","refactor","maintenance","custom").contains(request.category())) throw new IllegalArgumentException("Unsupported workflow category");
    return db.inTenant(org, jdbc -> {
      if (request.projectId() != null) requireProject(jdbc, org, request.projectId());
      UUID id = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_workflow_definition(id, organization_id, project_id, workflow_code, name, category, description, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 'active', ?)", id, org, request.projectId(), request.workflowCode(), request.name(), request.category(), request.description(), user);
      audit(jdbc, org, request.projectId(), user, "workflow.created", id);
      return ApiMaps.camel(findWorkflow(jdbc, org, id));
    });
  }
  public List<Map<String,Object>> versions(UUID org, UUID workflowId) { return db.inTenant(org, jdbc -> { findWorkflow(jdbc, org, workflowId); return ApiMaps.camel(jdbc.queryForList("SELECT id, version_no, spec_schema_version, checksum, status, published_at, created_at FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ? ORDER BY version_no DESC", org, workflowId)); }); }
  public Map<String,Object> createVersion(UUID org, UUID user, UUID workflowId, VersionRequest request) {
    if (request == null || request.spec() == null) throw new IllegalArgumentException("spec is required");
    return db.inTenant(org, jdbc -> {
      Map<String,Object> workflow = findWorkflow(jdbc, org, workflowId);
      int next = jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ?", Integer.class, org, workflowId);
      UUID id = UUID.randomUUID(); String graphJson = write(request.spec()); String schemaVersion = blank(request.specSchemaVersion()) ? "1.0" : request.specSchemaVersion();
      jdbc.update("INSERT INTO forgecore.fc_workflow_version(id, organization_id, workflow_id, version_no, spec_schema_version, spec_json, checksum, status, created_by) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, 'draft', ?)", id, org, workflowId, next, schemaVersion, graphJson, checksum(graphJson), user);
      for (WorkflowNode node : request.spec().nodes()) {
        Map<String,Object> config = node.config() == null ? Map.of() : node.config();
        Map<String,Object> retry = mapValue(config.get("retryPolicy"));
        if (retry.isEmpty()) retry = Map.of("maximumAttempts", 1);
        Map<String,Object> outputSchema = mapValue(config.get("outputSchema"));
        Map<String,Object> budget = node.maxTokens() == null ? Map.of() : Map.of("maxTokens", node.maxTokens());
        jdbc.update("INSERT INTO forgecore.fc_workflow_node(id, organization_id, workflow_version_id, node_key, node_type, name, agent_version_id, config, input_mapping, output_schema, retry_policy, timeout_seconds, budget_config) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, '{}'::jsonb, ?::jsonb, ?::jsonb, ?, ?::jsonb)", UUID.randomUUID(), org, id, node.key(), node.type().name().toLowerCase(Locale.ROOT), node.key(), node.agentVersionId(), write(config), write(outputSchema), write(retry), node.timeoutSeconds() == null ? 900 : node.timeoutSeconds(), write(budget));
      }
      int order = 0;
      for (WorkflowEdge edge : request.spec().edges()) { boolean conditional = edge.condition() != null && !edge.condition().isBlank(); jdbc.update("INSERT INTO forgecore.fc_workflow_edge(id, organization_id, workflow_version_id, edge_key, from_node_key, to_node_key, edge_type, condition_expr, sort_order) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)", UUID.randomUUID(), org, id, edge.fromKey() + "->" + edge.toKey() + "-" + (order++), edge.fromKey(), edge.toKey(), conditional ? "condition" : "sequence", conditional ? write(Map.of("expression", edge.condition())) : "{}", order); }
      audit(jdbc, org, asUuid(workflow.get("project_id")), user, "workflow.version.created", id);
      return ApiMaps.camel(version(jdbc, org, id));
    });
  }
  public Map<String,Object> getVersion(UUID org, UUID versionId) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> row = jdbc.queryForList("SELECT id, workflow_id, version_no, spec_schema_version, checksum, status, published_at, created_at, spec_json::text AS spec_json FROM forgecore.fc_workflow_version WHERE organization_id = ? AND id = ?", org, versionId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow version not found"));
      Map<String,Object> result = ApiMaps.camel(row); Object spec = result.remove("specJson"); result.put("spec", readGraph(String.valueOf(spec))); return result;
    });
  }
  public Map<String,Object> diff(UUID org, UUID workflowId, UUID fromVersionId, UUID toVersionId) { return db.inTenant(org, jdbc -> { WorkflowGraph from = graph(jdbc, org, workflowId, fromVersionId); WorkflowGraph to = graph(jdbc, org, workflowId, toVersionId); String fromChecksum = jdbc.queryForObject("SELECT checksum FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ? AND id = ?", String.class, org, workflowId, fromVersionId); String toChecksum = jdbc.queryForObject("SELECT checksum FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ? AND id = ?", String.class, org, workflowId, toVersionId); Map<String,Object> out = new LinkedHashMap<>(); out.put("workflowId", workflowId); out.put("fromVersionId", fromVersionId); out.put("toVersionId", toVersionId); out.put("changed", !Objects.equals(fromChecksum, toChecksum)); out.put("fromChecksum", fromChecksum); out.put("toChecksum", toChecksum); out.put("fromNodeCount", from.nodes().size()); out.put("toNodeCount", to.nodes().size()); out.put("fromEdgeCount", from.edges().size()); out.put("toEdgeCount", to.edges().size()); return out; }); }
  public Map<String,Object> rollback(UUID org, UUID user, UUID workflowId, UUID versionId) { return db.inTenant(org, jdbc -> { Map<String,Object> row = jdbc.queryForList("SELECT status, spec_schema_version, spec_json::text AS spec_json FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ? AND id = ?", org, workflowId, versionId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow version not found")); if (!"published".equals(String.valueOf(row.get("status")))) throw new IllegalArgumentException("Only published workflow versions can be rolled back"); WorkflowGraph graph = readGraph(String.valueOf(row.get("spec_json"))); return createVersion(org, user, workflowId, new VersionRequest(String.valueOf(row.get("spec_schema_version")), graph)); }); }
  private WorkflowGraph graph(JdbcTemplate jdbc, UUID org, UUID workflowId, UUID versionId) { String spec = jdbc.query("SELECT spec_json::text FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ? AND id = ?", (rs, row) -> rs.getString(1), org, workflowId, versionId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow version not found")); return readGraph(spec); }
  public ValidationReport validate(UUID org, UUID versionId) { return db.inTenant(org, jdbc -> validateInternal(jdbc, org, versionId)); }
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
  private void requireProject(JdbcTemplate jdbc, UUID org, UUID projectId) { Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, projectId); if (count == null || count == 0) throw new IllegalArgumentException("Project not found"); }
  private Map<String,Object> findWorkflow(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.queryForList("SELECT id, workflow_code, name, category, status, project_id, created_at FROM forgecore.fc_workflow_definition WHERE organization_id = ? AND id = ?", org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow not found")); }
  private Map<String,Object> version(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.queryForList("SELECT id, version_no, spec_schema_version, checksum, status, published_at, created_at FROM forgecore.fc_workflow_version WHERE organization_id = ? AND id = ?", org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow version not found")); }
  private WorkflowGraph readGraph(String spec) { try { return json.readValue(spec, WorkflowGraph.class); } catch (Exception ex) { throw new IllegalArgumentException("Invalid SOP graph", ex); } }
  @SuppressWarnings("unchecked") private static Map<String,Object> mapValue(Object value) { return value instanceof Map<?,?> m ? (Map<String,Object>) m : Map.of(); }
  private static UUID asUuid(Object value) { return value instanceof UUID id ? id : null; }
  private static boolean blank(String value) { return value == null || value.isBlank(); }
  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID user, String action, UUID id) { jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, ?, 'user', ?, ?, 'workflow_version', ?, '{}'::jsonb)", org, project, user, action, id); }
  private String write(Object value) { try { return json.writeValueAsString(value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  private static String checksum(String value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))); } catch (Exception ex) { throw new IllegalStateException(ex); } }
  public record CreateWorkflow(UUID projectId, String workflowCode, String name, String category, String description) {}
  public record VersionRequest(String specSchemaVersion, WorkflowGraph spec) {}
}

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
      for (WorkflowEdge edge : request.spec().edges()) jdbc.update("INSERT INTO forgecore.fc_workflow_edge(id, organization_id, workflow_version_id, edge_key, from_node_key, to_node_key, sort_order) VALUES (?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID(), org, id, edge.fromKey() + "->" + edge.toKey() + "-" + (order++), edge.fromKey(), edge.toKey(), order);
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

package com.forgecore.app.workflow;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.domain.workflow.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class WorkflowService {
  private final TenantDatabase db; private final ObjectMapper json;
  public WorkflowService(TenantDatabase db, ObjectMapper json) { this.db = db; this.json = json; }
  public List<Map<String,Object>> list(UUID org) { return db.inTenant(org, jdbc -> jdbc.queryForList("SELECT id, workflow_code, name, category, status, created_at FROM forgecore.fc_workflow_definition WHERE organization_id = ? ORDER BY created_at DESC", org)); }
  public Map<String,Object> create(UUID org, UUID user, CreateWorkflow request) { UUID id = UUID.randomUUID(); return db.inTenant(org, jdbc -> { jdbc.update("INSERT INTO forgecore.fc_workflow_definition(id, organization_id, project_id, workflow_code, name, category, description, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 'active', ?)", id, org, request.projectId(), request.workflowCode(), request.name(), request.category(), request.description(), user); return jdbc.queryForList("SELECT id, workflow_code, name, category, status, created_at FROM forgecore.fc_workflow_definition WHERE id = ?", id).getFirst(); }); }
  public List<Map<String,Object>> versions(UUID org, UUID workflowId) { return db.inTenant(org, jdbc -> jdbc.queryForList("SELECT id, version_no, spec_schema_version, checksum, status, published_at, created_at FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ? ORDER BY version_no DESC", org, workflowId)); }
  public Map<String,Object> createVersion(UUID org, UUID user, UUID workflowId, VersionRequest request) { return db.inTenant(org, jdbc -> {
    int next = jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM forgecore.fc_workflow_version WHERE organization_id = ? AND workflow_id = ?", Integer.class, org, workflowId);
    UUID id = UUID.randomUUID(); String graphJson = write(request.spec());
    jdbc.update("INSERT INTO forgecore.fc_workflow_version(id, organization_id, workflow_id, version_no, spec_schema_version, spec_json, checksum, status, created_by) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, 'draft', ?)", id, org, workflowId, next, request.specSchemaVersion(), graphJson, checksum(graphJson), user);
    for (WorkflowNode node : request.spec().nodes()) jdbc.update("INSERT INTO forgecore.fc_workflow_node(id, organization_id, workflow_version_id, node_key, node_type, name, agent_version_id, timeout_seconds) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID(), org, id, node.key(), node.type().name().toLowerCase(), node.key(), node.agentVersionId(), node.timeoutSeconds() == null ? 900 : node.timeoutSeconds());
    int order = 0; for (WorkflowEdge edge : request.spec().edges()) jdbc.update("INSERT INTO forgecore.fc_workflow_edge(id, organization_id, workflow_version_id, edge_key, from_node_key, to_node_key, sort_order) VALUES (?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID(), org, id, edge.fromKey() + "->" + edge.toKey() + "-" + (order++), edge.fromKey(), edge.toKey(), order);
    return version(jdbc, org, id);
  }); }
  public ValidationReport validate(UUID org, UUID versionId) { return db.inTenant(org, jdbc -> validateInternal(jdbc, org, versionId)); }
  private ValidationReport validateInternal(JdbcTemplate jdbc, UUID org, UUID versionId) { String spec = jdbc.queryForObject("SELECT spec_json::text FROM forgecore.fc_workflow_version WHERE organization_id = ? AND id = ?", String.class, org, versionId); return WorkflowGraphValidator.validate(readGraph(spec)); }
  public Map<String,Object> publish(UUID org, UUID user, UUID versionId) { return db.inTenant(org, jdbc -> { ValidationReport report = validateInternal(jdbc, org, versionId); if (!report.valid()) throw new IllegalArgumentException("SOP validation failed: " + report.errors()); jdbc.update("UPDATE forgecore.fc_workflow_version SET status = 'published', published_by = ?, published_at = now() WHERE organization_id = ? AND id = ? AND status = 'draft'", user, org, versionId); return version(jdbc, org, versionId); }); }
  private Map<String,Object> version(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.queryForList("SELECT id, version_no, spec_schema_version, checksum, status, published_at, created_at FROM forgecore.fc_workflow_version WHERE organization_id = ? AND id = ?", org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow version not found")); }
  private WorkflowGraph readGraph(String spec) { try { return json.readValue(spec, WorkflowGraph.class); } catch (Exception ex) { throw new IllegalArgumentException("Invalid SOP graph", ex); } }
  private String write(Object value) { try { return json.writeValueAsString(value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  private static String checksum(String value) { try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))); } catch (Exception ex) { throw new IllegalStateException(ex); } }
  public record CreateWorkflow(UUID projectId, String workflowCode, String name, String category, String description) {}
  public record VersionRequest(String specSchemaVersion, WorkflowGraph spec) {}
}

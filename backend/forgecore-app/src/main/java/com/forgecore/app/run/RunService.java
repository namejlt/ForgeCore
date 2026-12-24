package com.forgecore.app.run;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.common.ApiMaps;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.domain.run.*;
import com.forgecore.domain.workflow.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class RunService {
  private final TenantDatabase db; private final ObjectMapper json;
  public RunService(TenantDatabase db, ObjectMapper json) { this.db = db; this.json = json; }
  public List<Map<String,Object>> list(UUID org) { return listVisible(org, null, true); }
  public List<Map<String,Object>> listVisible(UUID org, UUID userId, boolean admin) {
    return db.inTenant(org, jdbc -> admin
      ? ApiMaps.camel(jdbc.queryForList("SELECT r.id, r.project_id, r.workflow_version_id, v.workflow_id, r.requirement_id, r.display_name, r.status, r.current_node_key, r.created_at, r.started_at, r.completed_at, r.total_tokens, r.total_cost FROM forgecore.fc_workflow_run r JOIN forgecore.fc_workflow_version v ON v.id = r.workflow_version_id AND v.organization_id = r.organization_id WHERE r.organization_id = ? ORDER BY r.created_at DESC", org))
      : ApiMaps.camel(jdbc.queryForList("SELECT r.id, r.project_id, r.workflow_version_id, v.workflow_id, r.requirement_id, r.display_name, r.status, r.current_node_key, r.created_at, r.started_at, r.completed_at, r.total_tokens, r.total_cost FROM forgecore.fc_workflow_run r JOIN forgecore.fc_workflow_version v ON v.id = r.workflow_version_id AND v.organization_id = r.organization_id WHERE r.organization_id = ? AND EXISTS (SELECT 1 FROM forgecore.fc_project_member m WHERE m.organization_id = r.organization_id AND m.project_id = r.project_id AND m.user_id = ?) ORDER BY r.created_at DESC", org, userId)));
  }
  public Map<String,Object> get(UUID org, UUID runId) { return db.inTenant(org, jdbc -> ApiMaps.camel(find(jdbc, org, runId, false))); }
  public Map<String,Object> create(UUID org, UUID user, CreateRun request) {
    if (request == null || request.projectId() == null || request.workflowVersionId() == null) throw new IllegalArgumentException("projectId and workflowVersionId are required");
    return db.inTenant(org, jdbc -> {
      requireProject(jdbc, org, request.projectId());
      if (request.requirementId() != null) {
        Integer requirementCount = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_requirement WHERE organization_id = ? AND id = ? AND project_id = ? AND deleted_at IS NULL", Integer.class, org, request.requirementId(), request.projectId());
        if (requirementCount == null || requirementCount == 0) throw new IllegalArgumentException("Requirement does not belong to project");
      }
      Map<String,Object> version = jdbc.queryForList("SELECT v.status, v.spec_json::text AS spec_json, w.project_id AS workflow_project_id FROM forgecore.fc_workflow_version v JOIN forgecore.fc_workflow_definition w ON w.id = v.workflow_id AND w.organization_id = v.organization_id WHERE v.organization_id = ? AND v.id = ?", org, request.workflowVersionId()).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow version not found"));
      if (!"published".equals(String.valueOf(version.get("status")))) throw new IllegalArgumentException("Workflow version must be published");
      UUID workflowProjectId = asUuid(version.get("workflow_project_id"));
      if (workflowProjectId != null && !workflowProjectId.equals(request.projectId())) throw new IllegalArgumentException("Workflow belongs to another project");
      List<UUID> selected = request.selectedRepositories() == null ? List.of() : request.selectedRepositories().stream().filter(Objects::nonNull).distinct().toList();
      for (UUID repositoryId : selected) {
        Integer repoCount = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project_repository pr JOIN forgecore.fc_repository r ON r.id = pr.repository_id AND r.organization_id = pr.organization_id WHERE pr.organization_id = ? AND pr.project_id = ? AND pr.repository_id = ? AND r.status = 'active'", Integer.class, org, request.projectId(), repositoryId);
        if (repoCount == null || repoCount == 0) throw new IllegalArgumentException("Repository does not belong to project: " + repositoryId);
      }
      UUID id = UUID.randomUUID(); String workflowId = "forgecore-run-" + id;
      Map<String,Object> snapshot = new LinkedHashMap<>(); if (request.input() != null) snapshot.putAll(request.input()); if (!selected.isEmpty()) snapshot.put("selectedRepositories", selected.stream().map(UUID::toString).toList());
      String displayName = request.displayName() == null || request.displayName().isBlank() ? "ForgeCore run" : request.displayName();
      jdbc.update("INSERT INTO forgecore.fc_workflow_run(id, organization_id, project_id, workflow_version_id, requirement_id, display_name, status, temporal_workflow_id, spec_snapshot, input_snapshot, started_by) VALUES (?, ?, ?, ?, ?, ?, 'queued', ?, ?::jsonb, ?::jsonb, ?)", id, org, request.projectId(), request.workflowVersionId(), request.requirementId(), displayName, workflowId, version.get("spec_json"), write(snapshot), user);
      outbox(jdbc, org, id, "RunCreated", Map.of("runId", id.toString(), "workflowVersionId", request.workflowVersionId().toString()));
      audit(jdbc, org, request.projectId(), user, "run.created", "run", id, id, Map.of("status", "queued"));
      return ApiMaps.camel(find(jdbc, org, id, false));
    });
  }
  public Map<String,Object> reconcile(UUID org, UUID user, UUID runId) { return db.inTenant(org, jdbc -> { Map<String,Object> run = find(jdbc, org, runId, true); int nodes = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_node_execution WHERE organization_id = ? AND run_id = ?", Integer.class, org, runId); int succeeded = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_node_execution WHERE organization_id = ? AND run_id = ? AND status = 'succeeded'", Integer.class, org, runId); int failed = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_node_execution WHERE organization_id = ? AND run_id = ? AND status = 'failed'", Integer.class, org, runId); int approvals = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_approval WHERE organization_id = ? AND run_id = ? AND status IN ('pending','escalated','information_required')", Integer.class, org, runId); Map<String,Object> report = new LinkedHashMap<>(); report.put("runId", runId); report.put("status", run.get("status")); report.put("currentNodeKey", run.get("current_node_key")); report.put("nodeCount", nodes); report.put("succeededNodes", succeeded); report.put("failedNodes", failed); report.put("pendingApprovals", approvals); report.put("consistent", !("running".equals(String.valueOf(run.get("status"))) && nodes == 0 && approvals == 0)); report.put("recommendedAction", approvals > 0 ? "await_approval" : failed > 0 ? "inspect_failed_node" : "observe_temporal"); audit(jdbc, org, asUuid(run.get("project_id")), user, "run.reconciled", "run", runId, runId, Map.of("status", String.valueOf(run.get("status")), "recommendedAction", report.get("recommendedAction"))); return report; }); }
  public Map<String,Object> transition(UUID org, UUID user, UUID runId, String action) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> current = find(jdbc, org, runId, true);
      RunStatus from = RunStatus.valueOf(String.valueOf(current.get("status")).toUpperCase(Locale.ROOT));
      RunStatus to = switch (action) { case "pause" -> RunStateMachine.pause(from); case "resume" -> from == RunStatus.BLOCKED ? RunStateMachine.transition(from, RunStatus.RUNNING) : RunStateMachine.resume(from); case "cancel" -> RunStateMachine.cancel(from); default -> throw new IllegalArgumentException("Unknown run action " + action); };
      int updated = jdbc.update("UPDATE forgecore.fc_workflow_run SET status = ?, updated_at = now() WHERE organization_id = ? AND id = ? AND status = ?", to.name().toLowerCase(Locale.ROOT), org, runId, from.name().toLowerCase(Locale.ROOT));
      if (updated == 0) throw new IllegalStateException("Run status changed concurrently");
      if ("cancel".equals(action)) {
        jdbc.update("UPDATE forgecore.fc_approval SET status = 'cancelled', decision = 'cancel', comment = COALESCE(comment, 'Run cancelled'), decided_at = COALESCE(decided_at, now()) WHERE organization_id = ? AND run_id = ? AND status IN ('pending','escalated','information_required')", org, runId);
        jdbc.update("UPDATE forgecore.fc_node_execution SET status = 'cancelled', completed_at = COALESCE(completed_at, now()), updated_at = now() WHERE organization_id = ? AND run_id = ? AND status IN ('pending','waiting_approval','running')", org, runId);
      }
      UUID projectId = asUuid(current.get("project_id")); outbox(jdbc, org, runId, "Run" + action.substring(0, 1).toUpperCase(Locale.ROOT) + action.substring(1), Map.of("runId", runId.toString(), "status", to.name().toLowerCase(Locale.ROOT))); audit(jdbc, org, projectId, user, "run." + action, "run", runId, runId, Map.of("status", to.name().toLowerCase(Locale.ROOT)));
      return ApiMaps.camel(find(jdbc, org, runId, false));
    });
  }
  public Map<String,Object> retry(UUID org, UUID user, UUID runId, RetryRun request) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> current = find(jdbc, org, runId, true);
      String status = String.valueOf(current.get("status"));
      if (!Set.of("blocked", "failed").contains(status)) {
        throw new IllegalArgumentException("Only blocked or failed runs can be retried, current status is " + status);
      }
      String requestedKey = request == null || request.fromNodeKey() == null ? null : request.fromNodeKey().trim();
      if (requestedKey == null || requestedKey.isBlank()) requestedKey = asText(current.get("current_node_key"));
      if (requestedKey == null || requestedKey.isBlank()) {
        requestedKey = jdbc.query("SELECT node_key FROM forgecore.fc_node_execution WHERE organization_id = ? AND run_id = ? AND status IN ('failed','blocked','waiting_approval') ORDER BY updated_at DESC LIMIT 1", (rs, row) -> rs.getString(1), org, runId).stream().findFirst().orElse(null);
      }
      if (requestedKey == null || requestedKey.isBlank()) throw new IllegalArgumentException("No failed or blocked node is available to retry");
      String spec = jdbc.queryForObject("SELECT spec_snapshot::text FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ?", String.class, org, runId);
      WorkflowGraph graph;
      try { graph = json.readValue(spec, WorkflowGraph.class); }
      catch (Exception ex) { throw new IllegalStateException("Invalid run workflow snapshot", ex); }
      final String fromNodeKey = requestedKey;
      if (graph.nodes().stream().noneMatch(node -> fromNodeKey.equals(node.key()))) {
        throw new IllegalArgumentException("Node is not part of this run: " + fromNodeKey);
      }
      boolean cascade = request == null || request.cascade() == null || request.cascade();
      Set<String> resetNodes = new LinkedHashSet<>();
      resetNodes.add(fromNodeKey);
      if (cascade) {
        Deque<String> queue = new ArrayDeque<>();
        queue.add(fromNodeKey);
        while (!queue.isEmpty()) {
          String source = queue.removeFirst();
          for (WorkflowEdge edge : graph.edges()) {
            if (source.equals(edge.fromKey()) && resetNodes.add(edge.toKey())) queue.addLast(edge.toKey());
          }
        }
      }
      jdbc.update("UPDATE forgecore.fc_approval SET status = 'cancelled', decision = 'cancel', comment = COALESCE(comment, 'Run retried'), decided_at = COALESCE(decided_at, now()) WHERE organization_id = ? AND run_id = ? AND status IN ('pending','escalated','information_required')", org, runId);
      for (String nodeKey : resetNodes) {
        jdbc.update("UPDATE forgecore.fc_node_execution SET status = 'pending', output_snapshot = '{}'::jsonb, error_code = NULL, error_message = NULL, completed_at = NULL, updated_at = now() WHERE organization_id = ? AND run_id = ? AND node_key = ?", org, runId, nodeKey);
      }
      jdbc.update("UPDATE forgecore.fc_workflow_run SET status = 'running', current_node_key = ?, completed_at = NULL, updated_at = now() WHERE organization_id = ? AND id = ?", fromNodeKey, org, runId);
      Map<String,Object> payload = new LinkedHashMap<>();
      payload.put("runId", runId.toString());
      payload.put("fromNodeKey", fromNodeKey);
      payload.put("cascade", cascade);
      outbox(jdbc, org, runId, "RunRetry", payload);
      audit(jdbc, org, asUuid(current.get("project_id")), user, "run.retry", "run", runId, runId, payload);
      return ApiMaps.camel(find(jdbc, org, runId, false));
    });
  }
  public List<Map<String,Object>> nodes(UUID org, UUID runId) { return db.inTenant(org, jdbc -> ApiMaps.camel(jdbc.queryForList("SELECT id, node_key, node_type, iteration_no, status, retry_count, input_snapshot::text AS input_snapshot, output_snapshot::text AS output_snapshot, error_code, error_message, started_at, completed_at FROM forgecore.fc_node_execution WHERE organization_id = ? AND run_id = ? ORDER BY created_at", org, runId))); }
  public List<Map<String,Object>> events(UUID org, UUID runId) { return db.inTenant(org, jdbc -> ApiMaps.camel(jdbc.queryForList("SELECT id, action, resource_type, resource_id, actor_type, actor_id, occurred_at, metadata::text AS metadata FROM forgecore.fc_audit_event WHERE organization_id = ? AND run_id = ? ORDER BY occurred_at", org, runId))); }
  private void requireProject(JdbcTemplate jdbc, UUID org, UUID projectId) { Integer exists = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, projectId); if (exists == null || exists == 0) throw new IllegalArgumentException("Project not found"); }
  private Map<String,Object> find(JdbcTemplate jdbc, UUID org, UUID id, boolean forUpdate) { String sql = "SELECT r.id, r.project_id, r.workflow_version_id, v.workflow_id, r.requirement_id, r.display_name, r.status, r.current_node_key, r.temporal_workflow_id, r.created_at, r.started_at, r.completed_at, r.total_tokens, r.total_cost FROM forgecore.fc_workflow_run r JOIN forgecore.fc_workflow_version v ON v.id = r.workflow_version_id AND v.organization_id = r.organization_id WHERE r.organization_id = ? AND r.id = ?" + (forUpdate ? " FOR UPDATE OF r" : ""); return jdbc.queryForList(sql, org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Run not found")); }
  private void outbox(JdbcTemplate jdbc, UUID org, UUID aggregate, String type, Map<String,Object> payload) { jdbc.update("INSERT INTO forgecore.fc_outbox_event(id, organization_id, aggregate_type, aggregate_id, event_type, payload) VALUES (?, ?, 'run', ?, ?, ?::jsonb)", UUID.randomUUID(), org, aggregate, type, write(payload)); }
  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID actor, String action, String resourceType, UUID resourceId, UUID runId, Map<String,Object> metadata) { jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, run_id, metadata) VALUES (?, ?, 'user', ?, ?, ?, ?, ?, ?::jsonb)", org, project, actor, action, resourceType, resourceId, runId, write(metadata)); }
  private static UUID asUuid(Object value) { return value instanceof UUID id ? id : null; }
  private static String asText(Object value) { return value == null ? null : String.valueOf(value); }
  private String write(Object value) { try { return json.writeValueAsString(value == null ? Map.of() : value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  public record CreateRun(UUID projectId, UUID workflowVersionId, UUID requirementId, String displayName, Map<String,Object> input, List<UUID> selectedRepositories) {}
  public record RetryRun(String fromNodeKey, Boolean cascade) {}
}

package com.forgecore.app.run;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.domain.run.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class RunService {
  private final TenantDatabase db; private final ObjectMapper json;
  public RunService(TenantDatabase db, ObjectMapper json) { this.db = db; this.json = json; }
  public List<Map<String,Object>> list(UUID org) { return db.inTenant(org, jdbc -> jdbc.queryForList("SELECT id, project_id, workflow_version_id, display_name, status, current_node_key, created_at, started_at, completed_at, total_tokens, total_cost FROM forgecore.fc_workflow_run WHERE organization_id = ? ORDER BY created_at DESC", org)); }
  public Map<String,Object> get(UUID org, UUID runId) { return db.inTenant(org, jdbc -> find(jdbc, org, runId)); }
  public Map<String,Object> create(UUID org, UUID user, CreateRun request) { return db.inTenant(org, jdbc -> {
    Map<String,Object> version = jdbc.queryForList("SELECT status, spec_json::text AS spec_json FROM forgecore.fc_workflow_version WHERE organization_id = ? AND id = ?", org, request.workflowVersionId()).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Workflow version not found"));
    if (!"published".equals(String.valueOf(version.get("status")))) throw new IllegalArgumentException("Workflow version must be published");
    UUID id = UUID.randomUUID(); String workflowId = "forgecore-run-" + id;
    jdbc.update("INSERT INTO forgecore.fc_workflow_run(id, organization_id, project_id, workflow_version_id, requirement_id, display_name, status, temporal_workflow_id, spec_snapshot, input_snapshot, started_by) VALUES (?, ?, ?, ?, ?, ?, 'queued', ?, ?::jsonb, ?::jsonb, ?)", id, org, request.projectId(), request.workflowVersionId(), request.requirementId(), request.displayName(), workflowId, version.get("spec_json"), write(request.input()), user);
    outbox(jdbc, org, id, "RunCreated", Map.of("runId", id.toString(), "workflowVersionId", request.workflowVersionId().toString()));
    audit(jdbc, org, request.projectId(), user, "run.created", "run", id, id, Map.of("status", "queued"));
    return find(jdbc, org, id);
  }); }
  public Map<String,Object> transition(UUID org, UUID user, UUID runId, String action) { return db.inTenant(org, jdbc -> {
    Map<String,Object> current = find(jdbc, org, runId); RunStatus from = RunStatus.valueOf(String.valueOf(current.get("status")).toUpperCase(Locale.ROOT));
    RunStatus to = switch (action) { case "pause" -> RunStateMachine.pause(from); case "resume" -> from == RunStatus.BLOCKED ? RunStateMachine.transition(from, RunStatus.RUNNING) : RunStateMachine.resume(from); case "cancel" -> RunStateMachine.cancel(from); default -> throw new IllegalArgumentException("Unknown run action " + action); };
    jdbc.update("UPDATE forgecore.fc_workflow_run SET status = ?, updated_at = now() WHERE organization_id = ? AND id = ?", to.name().toLowerCase(Locale.ROOT), org, runId);
    UUID projectId = (UUID) current.get("project_id"); outbox(jdbc, org, runId, "Run" + action.substring(0,1).toUpperCase(Locale.ROOT) + action.substring(1), Map.of("runId", runId.toString(), "status", to.name().toLowerCase(Locale.ROOT))); audit(jdbc, org, projectId, user, "run." + action, "run", runId, runId, Map.of("status", to.name().toLowerCase(Locale.ROOT)));
    return find(jdbc, org, runId);
  }); }
  public List<Map<String,Object>> nodes(UUID org, UUID runId) { return db.inTenant(org, jdbc -> jdbc.queryForList("SELECT id, node_key, node_type, iteration_no, status, retry_count, input_snapshot, output_snapshot, started_at, completed_at FROM forgecore.fc_node_execution WHERE organization_id = ? AND run_id = ? ORDER BY created_at", org, runId)); }
  public List<Map<String,Object>> events(UUID org, UUID runId) { return db.inTenant(org, jdbc -> jdbc.queryForList("SELECT id, action, resource_type, resource_id, actor_type, actor_id, occurred_at, metadata FROM forgecore.fc_audit_event WHERE organization_id = ? AND run_id = ? ORDER BY occurred_at", org, runId)); }
  private Map<String,Object> find(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.queryForList("SELECT id, project_id, workflow_version_id, requirement_id, display_name, status, current_node_key, temporal_workflow_id, created_at, started_at, completed_at, total_tokens, total_cost FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ?", org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Run not found")); }
  private void outbox(JdbcTemplate jdbc, UUID org, UUID aggregate, String type, Map<String,Object> payload) { jdbc.update("INSERT INTO forgecore.fc_outbox_event(id, organization_id, aggregate_type, aggregate_id, event_type, payload) VALUES (?, ?, 'run', ?, ?, ?::jsonb)", UUID.randomUUID(), org, aggregate, type, write(payload)); }
  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID actor, String action, String resourceType, UUID resourceId, UUID runId, Map<String,Object> metadata) { jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, run_id, metadata) VALUES (?, ?, 'user', ?, ?, ?, ?, ?, ?::jsonb)", org, project, actor, action, resourceType, resourceId, runId, write(metadata)); }
  private String write(Object value) { try { return json.writeValueAsString(value == null ? Map.of() : value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  public record CreateRun(UUID projectId, UUID workflowVersionId, UUID requirementId, String displayName, Map<String,Object> input, List<UUID> selectedRepositories) {}
}

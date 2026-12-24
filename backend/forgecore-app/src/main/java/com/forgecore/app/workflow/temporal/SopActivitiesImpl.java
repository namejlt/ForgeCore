package com.forgecore.app.workflow.temporal;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.approval.ApprovalService;
import com.forgecore.app.executor.AgentExecutionService;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.domain.workflow.*;
import java.util.*;
import org.springframework.stereotype.Service;
@Service
public class SopActivitiesImpl implements SopActivities {
  private static final TypeReference<WorkflowGraph> GRAPH = new TypeReference<>() {};
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private final TenantDatabase db; private final ObjectMapper json; private final AgentExecutionService agents; private final ApprovalService approvals;
  public SopActivitiesImpl(TenantDatabase db, ObjectMapper json, AgentExecutionService agents, ApprovalService approvals) { this.db = db; this.json = json; this.agents = agents; this.approvals = approvals; }
  @Override public WorkflowSnapshot loadRunSnapshot(UUID organizationId, UUID runId) {
    return db.inTenant(organizationId, jdbc -> {
      Map<String,Object> row = jdbc.queryForList("SELECT spec_snapshot::text AS spec_snapshot FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ?", organizationId, runId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Run not found"));
      WorkflowGraph graph; try { graph = json.readValue(String.valueOf(row.get("spec_snapshot")), GRAPH); } catch (Exception ex) { throw new IllegalStateException("Invalid SOP snapshot", ex); }
      List<NodeTask> nodes = ordered(graph).stream().map(n -> {
        Map<String,Object> config = new LinkedHashMap<>(n.config() == null ? Map.of() : n.config());
        if (n.timeoutSeconds() != null) config.put("timeoutSeconds", n.timeoutSeconds());
        if (n.maxTokens() != null) config.put("maxTokens", n.maxTokens());
        return new NodeTask(organizationId, runId, n.key(), n.type() == null ? "unknown" : n.type().name().toLowerCase(Locale.ROOT), n.agentVersionId(), config);
      }).toList();
      List<SopActivities.Edge> edges = graph.edges().stream().map(e -> new SopActivities.Edge(e.fromKey(), e.toKey(), e.condition())).toList();
      return new WorkflowSnapshot(organizationId, runId, nodes, edges);
    });
  }
  public ResumeState loadResumeState(UUID organizationId, UUID runId) {
    return db.inTenant(organizationId, jdbc -> {
      String runStatus = jdbc.query("SELECT status FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ?", (rs, row) -> rs.getString(1), organizationId, runId).stream().findFirst().orElse("running");
      List<Map<String,Object>> rows = jdbc.queryForList("SELECT node_key, status, output_snapshot::text AS output_snapshot FROM forgecore.fc_node_execution WHERE organization_id = ? AND run_id = ? ORDER BY created_at, id", organizationId, runId);
      Map<String,Map<String,Object>> outputs = new LinkedHashMap<>();
      Map<String,String> statuses = new LinkedHashMap<>();
      for (Map<String,Object> row : rows) {
        String key = String.valueOf(row.get("node_key"));
        String status = String.valueOf(row.get("status"));
        statuses.put(key, status);
        if ("succeeded".equals(status)) {
          Map<String,Object> output = readMap(row.get("output_snapshot"));
          if (output.isEmpty()) {
            output = new LinkedHashMap<>();
            output.put("status", "succeeded");
            output.put("summary", "已完成");
          }
          outputs.put(key, output);
        }
      }
      return new ResumeState(runStatus, outputs, statuses);
    });
  }
  private static List<WorkflowNode> ordered(WorkflowGraph graph) {
    Map<String,WorkflowNode> nodes = new LinkedHashMap<>(); for (WorkflowNode node : graph.nodes()) nodes.put(node.key(), node);
    Map<String,Integer> indegree = new LinkedHashMap<>(); nodes.keySet().forEach(k -> indegree.put(k, 0));
    Map<String,List<String>> outgoing = new HashMap<>();
    for (WorkflowEdge edge : graph.edges()) { if (nodes.containsKey(edge.fromKey()) && nodes.containsKey(edge.toKey())) { outgoing.computeIfAbsent(edge.fromKey(), k -> new ArrayList<>()).add(edge.toKey()); indegree.merge(edge.toKey(), 1, Integer::sum); } }
    Deque<String> queue = new ArrayDeque<>(); indegree.forEach((k, v) -> { if (v == 0) queue.add(k); });
    List<WorkflowNode> result = new ArrayList<>();
    while (!queue.isEmpty()) { String key = queue.remove(); result.add(nodes.get(key)); for (String next : outgoing.getOrDefault(key, List.of())) { int value = indegree.merge(next, -1, Integer::sum); if (value == 0) queue.add(next); } }
    for (WorkflowNode node : graph.nodes()) if (!result.contains(node)) result.add(node);
    return result;
  }
  @Override public NodeResult executeNode(UUID organizationId, NodeTask task) { return agents.execute(organizationId, task); }
  @Override public void recordNodeSkipped(UUID organizationId, NodeTask task) {
    db.inTenant(organizationId, jdbc -> {
      String nodeType = task.type() == null || task.type().isBlank() ? "node" : task.type().toLowerCase(Locale.ROOT);
      Map<String,Object> output = new LinkedHashMap<>();
      output.put("status", "skipped");
      output.put("summary", "条件分支未选中，节点已跳过");
      output.put("message", "Skipped by workflow routing");
      jdbc.update("INSERT INTO forgecore.fc_node_execution(id, organization_id, run_id, node_key, node_type, iteration_no, status, input_snapshot, output_snapshot, completed_at, updated_at) VALUES (?, ?, ?, ?, ?, 0, 'skipped', ?::jsonb, ?::jsonb, now(), now()) ON CONFLICT (run_id, node_key, iteration_no) DO UPDATE SET node_type = EXCLUDED.node_type, status = 'skipped', input_snapshot = EXCLUDED.input_snapshot, output_snapshot = EXCLUDED.output_snapshot, error_code = NULL, error_message = NULL, completed_at = now(), updated_at = now()",
          UUID.randomUUID(), organizationId, task.runId(), task.key(), nodeType,
          write(task.config() == null ? Map.of() : task.config()), write(output));
      return null;
    });
  }
  @Override public UUID createApproval(UUID organizationId, UUID runId, String nodeKey, String approvalCode, String approvalType, int iterationNo) { return approvals.createPending(organizationId, runId, nodeKey, approvalCode, approvalType, iterationNo); }
  @Override public void recordNodeFeedback(UUID organizationId, UUID runId, String nodeKey, String feedback) { db.inTenant(organizationId, jdbc -> { jdbc.update("UPDATE forgecore.fc_workflow_run SET input_snapshot = jsonb_set(COALESCE(input_snapshot, '{}'::jsonb), '{feedback}', to_jsonb(?::text), true), updated_at = now() WHERE organization_id = ? AND id = ?", feedback, organizationId, runId); jdbc.update("UPDATE forgecore.fc_node_execution SET feedback_snapshot = feedback_snapshot || jsonb_build_array(jsonb_build_object('feedback', ?::text, 'recordedAt', now())), updated_at = now() WHERE organization_id = ? AND run_id = ? AND node_key = ?", feedback, organizationId, runId, nodeKey); return null; }); }
  private String write(Object value) { try { return json.writeValueAsString(value == null ? Map.of() : value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  private Map<String,Object> readMap(Object value) { if (value == null) return new LinkedHashMap<>(); try { return new LinkedHashMap<>(json.readValue(String.valueOf(value), MAP)); } catch (Exception ex) { return new LinkedHashMap<>(); } }
  public record ResumeState(String runStatus, Map<String,Map<String,Object>> outputs, Map<String,String> statuses) {}
  @Override public void resetNodeExecutions(UUID organizationId, UUID runId, List<String> nodeKeys) {
    if (nodeKeys == null || nodeKeys.isEmpty()) return;
    db.inTenant(organizationId, jdbc -> {
      for (String nodeKey : nodeKeys) {
        jdbc.update("UPDATE forgecore.fc_node_execution SET status = 'pending', output_snapshot = '{}'::jsonb, error_code = NULL, error_message = NULL, completed_at = NULL, updated_at = now() WHERE organization_id = ? AND run_id = ? AND node_key = ? AND status <> 'cancelled'", organizationId, runId, nodeKey);
      }
      return null;
    });
  }
  @Override public void updateRunStatus(UUID organizationId, UUID runId, String status, String currentNodeKey) { db.inTenant(organizationId, jdbc -> { jdbc.update("UPDATE forgecore.fc_workflow_run SET status = ?, current_node_key = COALESCE(?, current_node_key), started_at = COALESCE(started_at, now()), completed_at = CASE WHEN ? IN ('completed','failed','cancelled','terminated') THEN COALESCE(completed_at, now()) ELSE completed_at END, updated_at = now() WHERE organization_id = ? AND id = ?", status, currentNodeKey, status, organizationId, runId); return null; }); }
}

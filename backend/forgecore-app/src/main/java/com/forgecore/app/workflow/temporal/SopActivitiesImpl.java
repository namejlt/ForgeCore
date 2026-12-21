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
  @Override public UUID createApproval(UUID organizationId, UUID runId, String nodeKey, String approvalCode, String approvalType, int iterationNo) { return approvals.createPending(organizationId, runId, nodeKey, approvalCode, approvalType, iterationNo); }
  @Override public void recordNodeFeedback(UUID organizationId, UUID runId, String nodeKey, String feedback) { db.inTenant(organizationId, jdbc -> { jdbc.update("UPDATE forgecore.fc_workflow_run SET input_snapshot = jsonb_set(COALESCE(input_snapshot, '{}'::jsonb), '{feedback}', to_jsonb(?::text), true), updated_at = now() WHERE organization_id = ? AND id = ?", feedback, organizationId, runId); jdbc.update("UPDATE forgecore.fc_node_execution SET feedback_snapshot = feedback_snapshot || jsonb_build_array(jsonb_build_object('feedback', ?::text, 'recordedAt', now())), updated_at = now() WHERE organization_id = ? AND run_id = ? AND node_key = ?", feedback, organizationId, runId, nodeKey); return null; }); }
  @Override public void updateRunStatus(UUID organizationId, UUID runId, String status, String currentNodeKey) { db.inTenant(organizationId, jdbc -> { jdbc.update("UPDATE forgecore.fc_workflow_run SET status = ?, current_node_key = COALESCE(?, current_node_key), started_at = COALESCE(started_at, now()), completed_at = CASE WHEN ? IN ('completed','failed','cancelled','terminated') THEN COALESCE(completed_at, now()) ELSE completed_at END, updated_at = now() WHERE organization_id = ? AND id = ?", status, currentNodeKey, status, organizationId, runId); return null; }); }
}

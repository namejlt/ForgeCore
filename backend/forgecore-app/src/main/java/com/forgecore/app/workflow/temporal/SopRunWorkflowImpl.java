package com.forgecore.app.workflow.temporal;
import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.*;
import java.time.Duration;
import java.util.*;
public class SopRunWorkflowImpl implements SopRunWorkflow {
  private RunWorkflowState status = new RunWorkflowState("created", null, null);
  private boolean paused; private boolean blocked; private boolean cancelled; private ApprovalSignal decision;
  @Override public void run(RunWorkflowInput input) {
    SopActivities activities = Workflow.newActivityStub(SopActivities.class, ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofMinutes(30)).build());
    SopActivities.WorkflowSnapshot snapshot = activities.loadRunSnapshot(input.organizationId(), input.runId());
    List<SopActivities.NodeTask> nodes = snapshot.nodes();
    List<SopActivities.Edge> edges = snapshot.edges() == null ? List.of() : snapshot.edges();
    boolean hasEdges = !edges.isEmpty(); Map<String,Map<String,Object>> outputs = new HashMap<>();
    Map<String,Integer> gateRuns = new HashMap<>();
    status = new RunWorkflowState("running", null, null);
    outer: for (int i = 0; i < nodes.size(); i++) {
      SopActivities.NodeTask node = nodes.get(i);
      if (!shouldExecute(node, edges, outputs, hasEdges)) { activities.recordNodeSkipped(input.organizationId(), node); continue; }
      if (!waitRunnable(activities, input, node.key())) return;
      status = new RunWorkflowState("running", node.key(), null);
      activities.updateRunStatus(input.organizationId(), input.runId(), "running", node.key());
      if ("human_gate".equalsIgnoreCase(node.type())) {
        int iteration = gateRuns.merge(node.key(), 1, Integer::sum) - 1;
        decision = null;
        String approvalCode = String.valueOf(node.config().getOrDefault("approvalCode", node.key().toUpperCase(Locale.ROOT)));
        String approvalType = String.valueOf(node.config().getOrDefault("approvalType", "business"));
        UUID approvalId = activities.createApproval(input.organizationId(), input.runId(), node.key(), approvalCode, approvalType, iteration);
        status = new RunWorkflowState("waiting_approval", node.key(), approvalId);
        activities.updateRunStatus(input.organizationId(), input.runId(), "waiting_approval", node.key());
        while (true) {
          ApprovalSignal resolved = awaitDecision(approvalId);
          if (resolved == null) { cancelRun(activities, input, node.key(), approvalId); return; }
          String value = resolved.decision() == null ? "" : resolved.decision();
          if ("cancel".equals(value)) { cancelRun(activities, input, node.key(), approvalId); return; }
          if ("approve".equals(value) || "approve_with_changes".equals(value)) {
            outputs.put(node.key(), Map.of("decision", value, "status", "approved")); decision = null; status = new RunWorkflowState("running", node.key(), approvalId);
            activities.updateRunStatus(input.organizationId(), input.runId(), "running", node.key());
            continue outer;
          }
          if ("request_changes".equals(value)) {
            int target = indexOf(nodes, resolved.feedbackTargetNodeKey());
            if (target < 0 || target >= i) {
              status = new RunWorkflowState("blocked", node.key(), approvalId);
              activities.updateRunStatus(input.organizationId(), input.runId(), "blocked", node.key());
              return;
            }
            activities.recordNodeFeedback(input.organizationId(), input.runId(), resolved.feedbackTargetNodeKey(), resolved.feedback());
            clearOutputs(nodes, target, outputs); decision = null; i = target - 1; status = new RunWorkflowState("running", resolved.feedbackTargetNodeKey(), approvalId);
            activities.updateRunStatus(input.organizationId(), input.runId(), "running", resolved.feedbackTargetNodeKey());
            continue outer;
          }
          if ("reject".equals(value)) {
            status = new RunWorkflowState("blocked", node.key(), approvalId);
            activities.updateRunStatus(input.organizationId(), input.runId(), "blocked", node.key());
            if (!awaitResumeOrCancel(activities, input, node.key(), approvalId)) return;
            outputs.remove(node.key()); i = i - 1; continue outer;
          }
          status = new RunWorkflowState("blocked", node.key(), approvalId);
          activities.updateRunStatus(input.organizationId(), input.runId(), "blocked", node.key());
          return;
        }
      } else {
        SopActivities.NodeResult result = activities.executeNode(input.organizationId(), node);
        if (cancelled) { cancelRun(activities, input, node.key(), null); return; }
        if (result == null || !"succeeded".equals(result.status())) {
          status = new RunWorkflowState("blocked", node.key(), null);
          activities.updateRunStatus(input.organizationId(), input.runId(), "blocked", node.key());
          if (!awaitResumeOrCancel(activities, input, node.key(), null)) return;
          i = i - 1; continue;
        }
        outputs.put(node.key(), result.output() == null ? Map.of() : result.output());
      }
    }
    boolean hasEnd = nodes.stream().anyMatch(n -> "end".equalsIgnoreCase(n.type())); boolean endExecuted = nodes.stream().anyMatch(n -> "end".equalsIgnoreCase(n.type()) && outputs.containsKey(n.key())); if (hasEdges && hasEnd && !endExecuted) { status = new RunWorkflowState("blocked", null, null); activities.updateRunStatus(input.organizationId(), input.runId(), "blocked", null); return; }
    if (!waitRunnable(activities, input, null)) return;
    status = new RunWorkflowState("completed", null, null); activities.updateRunStatus(input.organizationId(), input.runId(), "completed", null);
  }
  private ApprovalSignal awaitDecision(UUID approvalId) {
    while (true) {
      Workflow.await(() -> cancelled || (decision != null && approvalId.equals(decision.approvalId())));
      if (cancelled) return null;
      String value = decision.decision() == null ? "" : decision.decision();
      if ("provide_information".equals(value) || "escalate".equals(value)) { decision = null; continue; }
      return decision;
    }
  }
  private boolean waitRunnable(SopActivities activities, RunWorkflowInput input, String nodeKey) { Workflow.await(() -> !paused || cancelled); if (cancelled) { cancelRun(activities, input, nodeKey, null); return false; } return true; }
  private boolean awaitResumeOrCancel(SopActivities activities, RunWorkflowInput input, String nodeKey, UUID approvalId) { blocked = true; Workflow.await(() -> !blocked || cancelled); if (cancelled) { cancelRun(activities, input, nodeKey, approvalId); return false; } return true; }
  private void cancelRun(SopActivities activities, RunWorkflowInput input, String nodeKey, UUID approvalId) { status = new RunWorkflowState("cancelled", nodeKey, approvalId); activities.updateRunStatus(input.organizationId(), input.runId(), "cancelled", nodeKey); }
  private static boolean shouldExecute(SopActivities.NodeTask node, List<SopActivities.Edge> edges, Map<String,Map<String,Object>> outputs, boolean hasEdges) { if (!hasEdges) return true; if ("start".equalsIgnoreCase(node.type())) return true; List<SopActivities.Edge> incoming = edges.stream().filter(e -> Objects.equals(e.toKey(), node.key())).toList(); if (incoming.isEmpty()) return true; for (SopActivities.Edge edge : incoming) if (matches(edge.condition(), outputs.get(edge.fromKey()))) return true; return false; }
  private static boolean matches(String condition, Map<String,Object> output) { if (condition == null || condition.isBlank()) return true; String expression = condition.trim(); int op = expression.indexOf("=="); if (op > 0) { String key = expression.substring(0, op).trim(); String expected = expression.substring(op + 2).trim().replace("\"", "").replace("'", ""); Object actual = output == null ? null : output.get(key); if (actual == null) { if ("status".equals(key) && output != null) actual = output.get("status"); else if ("decision".equals(key) && output != null) actual = output.get("decision"); } return actual != null && String.valueOf(actual).equalsIgnoreCase(expected); } if (output == null) return false; Object value = output.get(expression); return value instanceof Boolean b ? b : value != null; }
  private static void clearOutputs(List<SopActivities.NodeTask> nodes, int fromIndex, Map<String,Map<String,Object>> outputs) { for (int i = fromIndex; i < nodes.size(); i++) outputs.remove(nodes.get(i).key()); }
  private static int indexOf(List<SopActivities.NodeTask> nodes, String key) { for (int i = 0; i < nodes.size(); i++) if (Objects.equals(nodes.get(i).key(), key)) return i; return -1; }
  @Override public void approvalDecided(ApprovalSignal signal) { if (signal != null) this.decision = signal; }
  @Override public void pause() { paused = true; }
  @Override public void resume() { paused = false; blocked = false; }
  @Override public void cancel() { cancelled = true; }
  @Override public RunWorkflowState state() { return status; }
}

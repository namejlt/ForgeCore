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
    Map<String,Integer> gateRuns = new HashMap<>();
    status = new RunWorkflowState("running", null, null);
    outer: for (int i = 0; i < nodes.size(); i++) {
      SopActivities.NodeTask node = nodes.get(i);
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
            decision = null; status = new RunWorkflowState("running", node.key(), approvalId);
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
            decision = null; i = target - 1; status = new RunWorkflowState("running", resolved.feedbackTargetNodeKey(), approvalId);
            activities.updateRunStatus(input.organizationId(), input.runId(), "running", resolved.feedbackTargetNodeKey());
            continue outer;
          }
          if ("reject".equals(value)) {
            status = new RunWorkflowState("blocked", node.key(), approvalId);
            activities.updateRunStatus(input.organizationId(), input.runId(), "blocked", node.key());
            if (!awaitResumeOrCancel(activities, input, node.key(), approvalId)) return;
            i = i - 1; continue outer;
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
      }
    }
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
  private static int indexOf(List<SopActivities.NodeTask> nodes, String key) { for (int i = 0; i < nodes.size(); i++) if (Objects.equals(nodes.get(i).key(), key)) return i; return -1; }
  @Override public void approvalDecided(ApprovalSignal signal) { if (signal != null) this.decision = signal; }
  @Override public void pause() { paused = true; }
  @Override public void resume() { paused = false; blocked = false; }
  @Override public void cancel() { cancelled = true; }
  @Override public RunWorkflowState state() { return status; }
}

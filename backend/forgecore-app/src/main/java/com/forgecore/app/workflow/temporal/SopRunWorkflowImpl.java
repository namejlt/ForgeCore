package com.forgecore.app.workflow.temporal;
import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.*;
import java.time.Duration;
import java.util.*;
public class SopRunWorkflowImpl implements SopRunWorkflow {
  private RunWorkflowState status = new RunWorkflowState("created", null, null);
  private boolean paused; private boolean cancelled; private ApprovalSignal decision;
  @Override public void run(RunWorkflowInput input) {
    SopActivities activities = Workflow.newActivityStub(SopActivities.class, ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofMinutes(30)).build());
    SopActivities.WorkflowSnapshot snapshot = activities.loadRunSnapshot(input.runId());
    status = new RunWorkflowState("running", null, null);
    for (SopActivities.NodeTask node : snapshot.nodes()) {
      if (cancelled) { status = new RunWorkflowState("cancelled", node.key(), null); return; }
      Workflow.await(() -> !paused);
      status = new RunWorkflowState("running", node.key(), null);
      if ("human_gate".equalsIgnoreCase(node.type())) {
        UUID approvalId = UUID.randomUUID(); decision = null; status = new RunWorkflowState("waiting_approval", node.key(), approvalId);
        Workflow.await(() -> decision != null || cancelled);
        if (cancelled) { status = new RunWorkflowState("cancelled", node.key(), approvalId); return; }
        if (!"approve".equals(decision.decision()) && !"approve_with_changes".equals(decision.decision())) { status = new RunWorkflowState("blocked", node.key(), approvalId); return; }
      } else {
        activities.executeNode(node);
      }
    }
    status = new RunWorkflowState("completed", null, null);
  }
  @Override public void approvalDecided(ApprovalSignal signal) { this.decision = signal; }
  @Override public void pause() { paused = true; }
  @Override public void resume() { paused = false; }
  @Override public void cancel() { cancelled = true; }
  @Override public RunWorkflowState state() { return status; }
}

package com.forgecore.app.workflow.temporal;
import io.temporal.workflow.*;
import java.util.*;
public interface SopRunWorkflow {
  @WorkflowMethod void run(RunWorkflowInput input);
  @SignalMethod void approvalDecided(ApprovalSignal signal);
  @SignalMethod void pause(); @SignalMethod void resume(); @SignalMethod void cancel();
  @QueryMethod RunWorkflowState state();
  record RunWorkflowInput(UUID runId, UUID workflowVersionId, Map<String,Object> input) {}
  record ApprovalSignal(UUID approvalId, String decision, String feedbackTargetNodeKey, String feedback) {}
  record RunWorkflowState(String status, String currentNodeKey, UUID pendingApprovalId) {}
}

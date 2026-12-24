package com.forgecore.app.outbox;
import java.util.Map;
import java.util.UUID;
public interface WorkflowStarter {
  void startRun(UUID organizationId, UUID runId, UUID workflowVersionId, Map<String,Object> input);
  void signalApproval(UUID organizationId, UUID runId, UUID approvalId, String decision, String feedbackTargetNodeKey, String feedback);
  void pause(UUID organizationId, UUID runId);
  void resume(UUID organizationId, UUID runId);
  default void retry(UUID organizationId, UUID runId, String fromNodeKey) { resume(organizationId, runId); }
  void cancel(UUID organizationId, UUID runId);
}

package com.forgecore.app.workflow.temporal;
import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;
import java.util.*;
@ActivityInterface
public interface SopActivities {
  @ActivityMethod WorkflowSnapshot loadRunSnapshot(UUID organizationId, UUID runId);
  @ActivityMethod NodeResult executeNode(UUID organizationId, NodeTask task);
  @ActivityMethod void recordNodeSkipped(UUID organizationId, NodeTask task);
  @ActivityMethod UUID createApproval(UUID organizationId, UUID runId, String nodeKey, String approvalCode, String approvalType, int iterationNo);
  @ActivityMethod void recordNodeFeedback(UUID organizationId, UUID runId, String nodeKey, String feedback);
  @ActivityMethod void updateRunStatus(UUID organizationId, UUID runId, String status, String currentNodeKey);
  @ActivityMethod void resetNodeExecutions(UUID organizationId, UUID runId, List<String> nodeKeys);
  record WorkflowSnapshot(UUID organizationId, UUID runId, List<NodeTask> nodes, List<Edge> edges) {}
  record Edge(String fromKey, String toKey, String condition) {}
  record NodeTask(UUID organizationId, UUID runId, String key, String type, UUID agentVersionId, Map<String,Object> config) {}
  record NodeResult(String nodeKey, String status, Map<String,Object> output) {}
}

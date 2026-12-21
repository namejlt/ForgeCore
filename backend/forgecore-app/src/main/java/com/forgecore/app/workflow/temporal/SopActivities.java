package com.forgecore.app.workflow.temporal;
import io.temporal.activity.ActivityMethod;
import java.util.*;
public interface SopActivities {
  @ActivityMethod WorkflowSnapshot loadRunSnapshot(UUID runId);
  @ActivityMethod NodeResult executeNode(NodeTask task);
  record WorkflowSnapshot(UUID runId, List<NodeTask> nodes) {}
  record NodeTask(String key, String type, UUID agentVersionId, Map<String,Object> config) {}
  record NodeResult(String nodeKey, String status, Map<String,Object> output) {}
}

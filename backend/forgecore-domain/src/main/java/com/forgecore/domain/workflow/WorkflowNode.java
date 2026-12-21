package com.forgecore.domain.workflow;
import java.util.Map;
import java.util.UUID;
public record WorkflowNode(String key, NodeType type, UUID agentVersionId, Integer timeoutSeconds, Long maxTokens, Map<String,Object> config) {
  public WorkflowNode(String key, NodeType type, UUID agentVersionId, Integer timeoutSeconds, Long maxTokens) { this(key, type, agentVersionId, timeoutSeconds, maxTokens, Map.of()); }
  public WorkflowNode { config = config == null ? Map.of() : Map.copyOf(config); }
}

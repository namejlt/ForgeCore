package com.forgecore.domain.workflow;

import java.util.Map;
import java.util.UUID;

public record WorkflowNode(
    String key,
    NodeType type,
    UUID agentVersionId,
    Integer timeoutSeconds,
    Long maxTokens,
    Map<String,Object> config,
    String name,
    Double x,
    Double y
) {
  public WorkflowNode(String key, NodeType type, UUID agentVersionId, Integer timeoutSeconds, Long maxTokens) {
    this(key, type, agentVersionId, timeoutSeconds, maxTokens, Map.of(), null, null, null);
  }

  public WorkflowNode(String key, NodeType type, UUID agentVersionId, Integer timeoutSeconds, Long maxTokens, Map<String,Object> config) {
    this(key, type, agentVersionId, timeoutSeconds, maxTokens, config, null, null, null);
  }

  public WorkflowNode {
    config = config == null ? Map.of() : config;
  }

  public String displayName() {
    return name == null || name.isBlank() ? key : name;
  }
}

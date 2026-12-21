package com.forgecore.domain.workflow;
import java.util.UUID;
public record WorkflowNode(String key, NodeType type, UUID agentVersionId, Integer timeoutSeconds, Long maxTokens) {}

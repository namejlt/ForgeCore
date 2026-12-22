package com.forgecore.domain.workflow;

public record WorkflowEdge(String fromKey, String toKey, String condition, String id, String label) {
  public WorkflowEdge(String fromKey, String toKey, String condition) {
    this(fromKey, toKey, condition, null, null);
  }
  public WorkflowEdge {
    condition = condition == null || condition.isBlank() ? null : condition.trim();
  }
}

package com.forgecore.domain.workflow;
import java.util.List;
public record WorkflowGraph(List<WorkflowNode> nodes, List<WorkflowEdge> edges) {
  public WorkflowGraph { nodes = nodes == null ? List.of() : List.copyOf(nodes); edges = edges == null ? List.of() : List.copyOf(edges); }
}

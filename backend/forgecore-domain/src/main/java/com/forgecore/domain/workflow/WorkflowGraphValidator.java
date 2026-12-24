package com.forgecore.domain.workflow;
import java.util.*;
public final class WorkflowGraphValidator {
  private WorkflowGraphValidator() {}
  public static ValidationReport validate(WorkflowGraph graph) {
    List<ValidationIssue> issues = new ArrayList<>();
    if (graph.nodes().isEmpty()) { issues.add(error("EMPTY_GRAPH", "Workflow must contain nodes")); return ValidationReport.of(issues); }
    Map<String, WorkflowNode> nodes = new LinkedHashMap<>();
    for (WorkflowNode node : graph.nodes()) {
      if (node.key() == null || node.key().isBlank()) issues.add(error("EMPTY_NODE_KEY", "Node key is required"));
      else if (nodes.putIfAbsent(node.key(), node) != null) issues.add(error("DUPLICATE_NODE_KEY", "Duplicate node key " + node.key()));
    }
    long starts = nodes.values().stream().filter(n -> n.type() == NodeType.START).count();
    long ends = nodes.values().stream().filter(n -> n.type() == NodeType.END).count();
    if (starts != 1) issues.add(error("START_COUNT", "Workflow requires exactly one start node"));
    if (ends != 1) issues.add(error("END_COUNT", "Workflow requires exactly one end node"));
    Map<String, Set<String>> outgoing = new HashMap<>();
    Map<String, Set<String>> incoming = new HashMap<>();
    Set<String> edgeKeys = new HashSet<>();
    for (WorkflowEdge edge : graph.edges()) {
      if (!nodes.containsKey(edge.fromKey())) issues.add(error("UNKNOWN_EDGE_FROM", "Unknown edge source " + edge.fromKey()));
      if (!nodes.containsKey(edge.toKey())) issues.add(error("UNKNOWN_EDGE_TO", "Unknown edge target " + edge.toKey()));
      if (Objects.equals(edge.fromKey(), edge.toKey())) issues.add(error("SELF_LOOP", "Self loop is not allowed at " + edge.fromKey()));
      if (!edgeKeys.add(edge.fromKey() + "->" + edge.toKey())) issues.add(error("DUPLICATE_EDGE", "Duplicate edge " + edge.fromKey() + " -> " + edge.toKey()));
      outgoing.computeIfAbsent(edge.fromKey(), k -> new LinkedHashSet<>()).add(edge.toKey());
      incoming.computeIfAbsent(edge.toKey(), k -> new LinkedHashSet<>()).add(edge.fromKey());
    }
    for (WorkflowNode node : nodes.values()) {
      if (!WorkflowSemantics.isSupportedNodeType(node.type())) issues.add(error("UNSUPPORTED_NODE_TYPE", "Node type is not implemented by the runtime: " + node.type() + " at " + node.key()));
      if (node.type() == NodeType.AGENT && node.agentVersionId() == null) issues.add(error("AGENT_VERSION_REQUIRED", "Agent node " + node.key() + " must bind an agent version"));
      if (node.timeoutSeconds() != null && node.timeoutSeconds() <= 0) issues.add(error("INVALID_TIMEOUT", "Timeout must be positive at " + node.key()));
      if (node.maxTokens() != null && node.maxTokens() <= 0) issues.add(error("INVALID_BUDGET", "Token budget must be positive at " + node.key()));
      Object maxAttemptsValue = node.config().get("maxAttempts");
      if (maxAttemptsValue != null) {
        Integer attempts = intValue(maxAttemptsValue);
        if (attempts == null || attempts < 1 || attempts > 9) issues.add(error("INVALID_MAX_ATTEMPTS", "Max attempts must be between 1 and 9 at " + node.key()));
      }
      String joinRule = node.config().get("joinRule") == null ? WorkflowSemantics.JOIN_ALL_SUCCESS : String.valueOf(node.config().get("joinRule"));
      if (!Set.of(WorkflowSemantics.JOIN_ALL_SUCCESS, WorkflowSemantics.JOIN_NONE_FAILED_MIN_ONE_SUCCESS).contains(joinRule)) issues.add(error("INVALID_JOIN_RULE", "Unsupported join rule at " + node.key() + ": " + joinRule));
      List<WorkflowEdge> incomingEdges = graph.edges().stream().filter(edge -> Objects.equals(edge.toKey(), node.key())).toList();
      boolean conditionalJoin = incomingEdges.size() > 1 && incomingEdges.stream().anyMatch(edge -> edge.condition() != null && !edge.condition().isBlank());
      if (conditionalJoin && "all_success".equals(joinRule)) issues.add(warning("CONDITIONAL_JOIN_ALL_SUCCESS", "Node " + node.key() + " joins conditional branches with all_success; unselected branches will skip it. Choose none_failed_min_one_success when any successful upstream should continue."));
    }
    if (hasCycle(nodes.keySet(), outgoing)) issues.add(error("CYCLE_DETECTED", "Workflow graph contains a cycle"));
    String startKey = nodes.values().stream().filter(n -> n.type() == NodeType.START).map(WorkflowNode::key).findFirst().orElse(null);
    String endKey = nodes.values().stream().filter(n -> n.type() == NodeType.END).map(WorkflowNode::key).findFirst().orElse(null);
    if (startKey != null) { Set<String> fromStart = reachable(startKey, outgoing); for (String key : nodes.keySet()) if (!fromStart.contains(key)) issues.add(error("UNREACHABLE_NODE", "Node is unreachable from start: " + key)); }
    if (endKey != null) {
      Set<String> canReachEnd = reachable(endKey, incoming);
      for (String key : nodes.keySet()) if (!key.equals(endKey) && !canReachEnd.contains(key)) issues.add(error("NO_PATH_TO_END", "Node cannot reach end: " + key));
    }
    return ValidationReport.of(issues);
  }
  private static boolean hasCycle(Set<String> nodes, Map<String, Set<String>> outgoing) {
    Map<String, Integer> indegree = new HashMap<>(); nodes.forEach(n -> indegree.put(n, 0));
    outgoing.values().forEach(targets -> targets.forEach(t -> indegree.computeIfPresent(t, (k, v) -> v + 1)));
    Deque<String> queue = new ArrayDeque<>(); indegree.forEach((n, d) -> { if (d == 0) queue.add(n); });
    int visited = 0;
    while (!queue.isEmpty()) { String n = queue.remove(); visited++; for (String t : outgoing.getOrDefault(n, Set.of())) { int d = indegree.merge(t, -1, Integer::sum); if (d == 0) queue.add(t); } }
    return visited != nodes.size();
  }
  private static Set<String> reachable(String start, Map<String, Set<String>> graph) {
    Set<String> seen = new LinkedHashSet<>(); Deque<String> queue = new ArrayDeque<>(); queue.add(start);
    while (!queue.isEmpty()) { String n = queue.remove(); if (seen.add(n)) queue.addAll(graph.getOrDefault(n, Set.of())); }
    return seen;
  }
  private static Integer intValue(Object value) {
    if (value instanceof Number number) return number.intValue();
    try { return Integer.parseInt(String.valueOf(value)); } catch (Exception ex) { return null; }
  }
  private static ValidationIssue error(String code, String message) { return new ValidationIssue(code, message, ValidationIssue.Severity.ERROR); }
  private static ValidationIssue warning(String code, String message) { return new ValidationIssue(code, message, ValidationIssue.Severity.WARNING); }
}

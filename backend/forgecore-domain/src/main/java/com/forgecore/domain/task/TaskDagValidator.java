package com.forgecore.domain.task;
import java.util.*;
public final class TaskDagValidator {
  private TaskDagValidator() {}
  public static TaskDagReport validate(List<DevelopmentTaskNode> tasks) {
    List<String> errors = new ArrayList<>(); if (tasks == null || tasks.isEmpty()) return new TaskDagReport(false, List.of("Task DAG is empty"));
    Map<String, DevelopmentTaskNode> byKey = new LinkedHashMap<>(); Map<String, Set<String>> outgoing = new LinkedHashMap<>(); Map<String, Integer> indegree = new LinkedHashMap<>();
    for (DevelopmentTaskNode task : tasks) {
      if (task.key() == null || task.key().isBlank()) errors.add("Task key is required");
      else if (byKey.putIfAbsent(task.key(), task) != null) errors.add("Duplicate task key: " + task.key());
      outgoing.putIfAbsent(task.key(), new LinkedHashSet<>()); indegree.putIfAbsent(task.key(), 0);
    }
    for (DevelopmentTaskNode task : tasks) {
      for (String dep : task.dependencies()) {
        if (task.key().equals(dep)) errors.add("Task cannot depend on itself: " + task.key());
        else if (!byKey.containsKey(dep)) errors.add("Unknown dependency " + dep + " for task " + task.key());
        else { if (outgoing.get(dep).add(task.key())) indegree.merge(task.key(), 1, Integer::sum); }
      }
    }
    Deque<String> queue = new ArrayDeque<>(); indegree.forEach((key, degree) -> { if (degree == 0) queue.add(key); }); int visited = 0;
    while (!queue.isEmpty()) { String key = queue.remove(); visited++; for (String next : outgoing.getOrDefault(key, Set.of())) { int degree = indegree.merge(next, -1, Integer::sum); if (degree == 0) queue.add(next); } }
    if (visited != byKey.size()) errors.add("Task dependency graph contains a cycle");
    return new TaskDagReport(errors.isEmpty(), List.copyOf(errors));
  }
}

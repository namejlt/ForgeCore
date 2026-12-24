package com.forgecore.app.outbox;

import com.forgecore.app.workflow.temporal.SopActivities;
import com.forgecore.app.workflow.temporal.SopActivitiesImpl;
import com.forgecore.domain.workflow.WorkflowEdge;
import com.forgecore.domain.workflow.WorkflowSemantics;
import jakarta.annotation.PreDestroy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "forgecore.local-runtime.enabled", havingValue = "true")
public class LocalWorkflowStarter implements WorkflowStarter {
  private static final Logger log = LoggerFactory.getLogger(LocalWorkflowStarter.class);
  private static final String RUNNING = "running";
  private static final String PENDING = "pending";
  private static final String SUCCEEDED = "succeeded";
  private static final String SKIPPED = "skipped";
  private final SopActivitiesImpl activities;
  private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> daemon(runnable, "forgecore-local-workflow"));
  private final ExecutorService nodeExecutor = Executors.newCachedThreadPool(runnable -> daemon(runnable, "forgecore-local-node"));
  private final ConcurrentMap<UUID, Control> runs = new ConcurrentHashMap<>();

  public LocalWorkflowStarter(SopActivitiesImpl activities) { this.activities = activities; }

  @Override public void startRun(UUID organizationId, UUID runId, UUID workflowVersionId, Map<String,Object> input) { startResume(organizationId, runId); }
  @Override public void signalApproval(UUID organizationId, UUID runId, UUID approvalId, String decision, String target, String feedback) {
    Control control = runs.get(runId);
    if (control == null) { startResume(organizationId, runId); control = runs.get(runId); }
    if (control != null) { control.decisions.put(approvalId, new Signal(approvalId, decision, target, feedback)); synchronized (control) { control.notifyAll(); } }
  }
  @Override public void pause(UUID organizationId, UUID runId) { Control c = runs.get(runId); if (c != null) synchronized (c) { c.paused = true; c.notifyAll(); } }
  @Override public void resume(UUID organizationId, UUID runId) {
    Control c = runs.get(runId); if (c == null) { startResume(organizationId, runId); c = runs.get(runId); }
    if (c != null) synchronized (c) { c.paused = false; c.blocked = false; c.notifyAll(); }
  }
  @Override public void retry(UUID organizationId, UUID runId, String fromNodeKey) {
    Control c = runs.get(runId); if (c == null) { startResume(organizationId, runId); c = runs.get(runId); }
    if (c != null) synchronized (c) { c.retryFromNodeKey = fromNodeKey; c.paused = false; c.blocked = false; c.notifyAll(); }
  }
  private void startResume(UUID organizationId, UUID runId) { Control c = new Control(); if (runs.putIfAbsent(runId, c) == null) executor.submit(() -> execute(c, organizationId, runId)); }
  @Override public void cancel(UUID organizationId, UUID runId) { Control c = runs.get(runId); if (c != null) synchronized (c) { c.cancelled = true; c.notifyAll(); } }

  private void execute(Control control, UUID org, UUID runId) {
    try {
      SopActivitiesImpl.ResumeState resumeState = activities.loadResumeState(org, runId);
      if (Set.of("completed", "cancelled", "failed", "terminated").contains(resumeState.runStatus())) return;
      SopActivities.WorkflowSnapshot snapshot = activities.loadRunSnapshot(org, runId);
      List<SopActivities.NodeTask> nodes = snapshot.nodes();
      List<SopActivities.Edge> edges = snapshot.edges() == null ? List.of() : snapshot.edges();
      Map<String, SopActivities.NodeTask> nodeByKey = new LinkedHashMap<>();
      for (SopActivities.NodeTask node : nodes) nodeByKey.put(node.key(), node);
      Map<String, Map<String,Object>> outputs = new HashMap<>(resumeState.outputs());
      Map<String, String> states = new HashMap<>();
      Set<String> resolved = new HashSet<>();
      for (SopActivities.NodeTask node : nodes) {
        String status = resumeState.statuses().get(node.key());
        if (SUCCEEDED.equals(status) || SKIPPED.equals(status)) { states.put(node.key(), status); resolved.add(node.key()); }
        else states.put(node.key(), PENDING);
      }
      if (!resumeState.outputs().isEmpty()) resolved.addAll(resumeState.outputs().keySet().stream().filter(nodeByKey::containsKey).toList());
      ExecutorCompletionService<NodeOutcome> completions = new ExecutorCompletionService<>(nodeExecutor);
      Map<String, Future<NodeOutcome>> running = new LinkedHashMap<>();
      List<String> blockedNodes = new ArrayList<>();
      while (true) {
        if (control.cancelled) { cancelRunning(running); activities.updateRunStatus(org, runId, "cancelled", null); return; }
        Future<NodeOutcome> done;
        while ((done = completions.poll()) != null) {
          NodeOutcome outcome = done.get();
          if (!running.containsKey(outcome.key())) continue;
          running.remove(outcome.key());
          if ("SUCCEEDED".equals(outcome.status())) {
            states.put(outcome.key(), SUCCEEDED);
            outputs.put(outcome.key(), outcome.output() == null ? Map.of() : outcome.output());
            resolved.add(outcome.key());
          } else if ("CANCELLED".equals(outcome.status())) {
            cancelRunning(running);
            activities.updateRunStatus(org, runId, "cancelled", outcome.key());
            return;
          } else if ("REWORK".equals(outcome.status())) {
            Set<String> rewind = rewindSubgraph(nodes, edges, states, outputs, resolved, outcome.targetNodeKey());
            if (rewind == null) {
              states.put(outcome.key(), "blocked");
              blockedNodes.add(outcome.key());
            } else {
              cancelKeys(running, rewind);
              activities.resetNodeExecutions(org, runId, new ArrayList<>(rewind));
              blockedNodes.removeIf(rewind::contains);
              activities.updateRunStatus(org, runId, RUNNING, outcome.targetNodeKey());
            }
          } else {
            states.put(outcome.key(), "blocked");
            if (!blockedNodes.contains(outcome.key())) blockedNodes.add(outcome.key());
          }
        }
        if (!blockedNodes.isEmpty()) {
          String blockedKey = blockedNodes.getLast();
          activities.updateRunStatus(org, runId, "blocked", blockedKey);
          if (!awaitResume(control, org, runId, blockedKey)) return;
          String retryFrom = control.retryFromNodeKey;
          control.retryFromNodeKey = null;
          Set<String> reset;
          if (retryFrom != null && !retryFrom.isBlank()) {
            reset = rewindSubgraph(nodes, edges, states, outputs, resolved, retryFrom);
            if (reset == null) reset = Set.copyOf(blockedNodes);
          } else {
            reset = new LinkedHashSet<>(blockedNodes);
            for (String key : reset) { states.put(key, PENDING); outputs.remove(key); resolved.remove(key); }
          }
          cancelKeys(running, reset);
          activities.resetNodeExecutions(org, runId, new ArrayList<>(reset));
          blockedNodes.clear();
          activities.updateRunStatus(org, runId, RUNNING, retryFrom);
          continue;
        }
        if (control.paused) { sleepQuietly(150); continue; }

        boolean progress = false;
        for (SopActivities.NodeTask node : nodes) {
          if (resolved.contains(node.key()) || running.containsKey(node.key())) continue;
          List<SopActivities.Edge> incomingEdges = edges.stream().filter(edge -> Objects.equals(edge.toKey(), node.key())).toList();
          if (incomingEdges.stream().anyMatch(edge -> !resolved.contains(edge.fromKey()))) continue;
          List<WorkflowEdge> incoming = incomingEdges.stream().map(edge -> new WorkflowEdge(edge.fromKey(), edge.toKey(), edge.condition())).toList();
          String joinRule = node.config() == null ? WorkflowSemantics.JOIN_ALL_SUCCESS : String.valueOf(node.config().getOrDefault("joinRule", WorkflowSemantics.JOIN_ALL_SUCCESS));
          if (!WorkflowSemantics.shouldExecute(incoming, outputs, resolved, joinRule)) {
            activities.recordNodeSkipped(org, node);
            states.put(node.key(), SKIPPED);
            resolved.add(node.key());
            progress = true;
            continue;
          }
          states.put(node.key(), RUNNING);
          running.put(node.key(), completions.submit(() -> runNode(control, org, runId, node)));
          progress = true;
        }

        if (!running.isEmpty()) {
          Future<NodeOutcome> future = completions.poll(200, TimeUnit.MILLISECONDS);
          if (future != null) {
            NodeOutcome outcome = future.get();
            if (running.containsKey(outcome.key())) {
              running.remove(outcome.key());
              if ("SUCCEEDED".equals(outcome.status())) {
                states.put(outcome.key(), SUCCEEDED);
                outputs.put(outcome.key(), outcome.output() == null ? Map.of() : outcome.output());
                resolved.add(outcome.key());
              } else if ("CANCELLED".equals(outcome.status())) {
                cancelRunning(running);
                activities.updateRunStatus(org, runId, "cancelled", outcome.key());
                return;
              } else if ("REWORK".equals(outcome.status())) {
                Set<String> rewind = rewindSubgraph(nodes, edges, states, outputs, resolved, outcome.targetNodeKey());
                if (rewind == null) { states.put(outcome.key(), "blocked"); blockedNodes.add(outcome.key()); }
                else {
                  cancelKeys(running, rewind);
                  activities.resetNodeExecutions(org, runId, new ArrayList<>(rewind));
                  activities.updateRunStatus(org, runId, RUNNING, outcome.targetNodeKey());
                }
              } else { states.put(outcome.key(), "blocked"); blockedNodes.add(outcome.key()); }
            }
          }
          continue;
        }
        if (progress) continue;
        String endKey = nodes.stream().filter(node -> "end".equalsIgnoreCase(node.type())).map(SopActivities.NodeTask::key).findFirst().orElse(null);
        boolean allResolved = resolved.size() >= nodeByKey.size();
        if (allResolved && (endKey == null || SUCCEEDED.equals(states.get(endKey)))) {
          if (!waitRunnable(control, org, runId, null)) return;
          activities.updateRunStatus(org, runId, "completed", null);
          return;
        }
        if (allResolved && endKey != null && SKIPPED.equals(states.get(endKey))) {
          activities.updateRunStatus(org, runId, "blocked", endKey);
          return;
        }
        activities.updateRunStatus(org, runId, "failed", null);
        return;
      }
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      try { activities.updateRunStatus(org, runId, "cancelled", null); } catch (Exception ignored) {}
    } catch (Exception ex) {
      log.warn("Local SOP run {} failed: {}", runId, ex.getMessage());
      try { activities.updateRunStatus(org, runId, "failed", null); } catch (Exception ignored) {}
    } finally {
      runs.remove(runId, control);
      synchronized (control) { control.finished = true; control.notifyAll(); }
    }
  }

  private NodeOutcome runNode(Control control, UUID org, UUID runId, SopActivities.NodeTask node) throws InterruptedException {
    if (!waitRunnable(control, org, runId, node.key())) return new NodeOutcome(node.key(), "CANCELLED", Map.of(), null);
    activities.updateRunStatus(org, runId, RUNNING, node.key());
    if ("human_gate".equalsIgnoreCase(node.type())) return runGate(control, org, runId, node);
    int maxAttempts = Math.max(1, intValue(node.config() == null ? null : node.config().get("maxAttempts"), 1));
    for (int attempt = 1; attempt <= maxAttempts; attempt++) {
      SopActivities.NodeResult result = activities.executeNode(org, node);
      if (control.cancelled) return new NodeOutcome(node.key(), "CANCELLED", Map.of(), null);
      if (result != null && SUCCEEDED.equals(result.status())) return new NodeOutcome(node.key(), "SUCCEEDED", result.output() == null ? Map.of() : result.output(), null);
    }
    return new NodeOutcome(node.key(), "FAILED", Map.of(), null);
  }

  private NodeOutcome runGate(Control control, UUID org, UUID runId, SopActivities.NodeTask node) throws InterruptedException {
    String approvalCode = String.valueOf(node.config().getOrDefault("approvalCode", node.key().toUpperCase(java.util.Locale.ROOT)));
    String approvalType = String.valueOf(node.config().getOrDefault("approvalType", "business"));
    UUID approvalId = activities.createApproval(org, runId, node.key(), approvalCode, approvalType, 0);
    activities.updateRunStatus(org, runId, "waiting_approval", node.key());
    while (true) {
      Signal signal = awaitDecision(control, approvalId);
      if (signal == null) return new NodeOutcome(node.key(), "CANCELLED", Map.of(), null);
      String value = signal.decision == null ? "" : signal.decision;
      if ("provide_information".equals(value) || "escalate".equals(value)) continue;
      if ("cancel".equals(value)) return new NodeOutcome(node.key(), "CANCELLED", Map.of(), null);
      if ("approve".equals(value) || "approve_with_changes".equals(value)) return new NodeOutcome(node.key(), "SUCCEEDED", Map.of("decision", value, "status", "approved", "summary", "Approval completed"), null);
      if ("request_changes".equals(value)) {
        if (signal.feedbackTargetNodeKey != null && !signal.feedbackTargetNodeKey.isBlank()) activities.recordNodeFeedback(org, runId, signal.feedbackTargetNodeKey, signal.feedback);
        return new NodeOutcome(node.key(), "REWORK", Map.of(), signal.feedbackTargetNodeKey);
      }
      return new NodeOutcome(node.key(), "REJECTED", Map.of(), null);
    }
  }

  private boolean waitRunnable(Control control, UUID org, UUID runId, String nodeKey) throws InterruptedException {
    synchronized (control) {
      while (control.paused && !control.cancelled) control.wait(500);
      if (!control.cancelled) return true;
    }
    activities.updateRunStatus(org, runId, "cancelled", nodeKey);
    return false;
  }

  private boolean awaitResume(Control control, UUID org, UUID runId, String nodeKey) throws InterruptedException {
    synchronized (control) {
      control.blocked = true;
      while (control.blocked && !control.cancelled) control.wait(500);
      if (!control.cancelled) return true;
    }
    activities.updateRunStatus(org, runId, "cancelled", nodeKey);
    return false;
  }

  private Signal awaitDecision(Control control, UUID approvalId) throws InterruptedException {
    synchronized (control) {
      while (!control.cancelled && !control.decisions.containsKey(approvalId)) control.wait(500);
      if (control.cancelled) return null;
    }
    return control.decisions.remove(approvalId);
  }

  private Set<String> rewindSubgraph(
      List<SopActivities.NodeTask> nodes,
      List<SopActivities.Edge> edges,
      Map<String,String> states,
      Map<String,Map<String,Object>> outputs,
      Set<String> resolved,
      String targetKey) {
    if (targetKey == null || targetKey.isBlank() || !states.containsKey(targetKey)) return null;
    Set<String> keys = new LinkedHashSet<>();
    Deque<String> queue = new ArrayDeque<>();
    queue.add(targetKey);
    while (!queue.isEmpty()) {
      String key = queue.removeFirst();
      if (!keys.add(key)) continue;
      for (SopActivities.Edge edge : edges) if (key.equals(edge.fromKey()) && states.containsKey(edge.toKey())) queue.addLast(edge.toKey());
    }
    for (String key : keys) {
      states.put(key, PENDING);
      outputs.remove(key);
      resolved.remove(key);
    }
    return keys;
  }

  private static void cancelKeys(Map<String, Future<NodeOutcome>> running, Set<String> keys) {
    for (String key : new ArrayList<>(running.keySet())) {
      if (!keys.contains(key)) continue;
      Future<NodeOutcome> future = running.remove(key);
      if (future != null && !future.isDone()) future.cancel(true);
    }
  }

  private static void cancelRunning(Map<String, Future<NodeOutcome>> running) {
    for (Future<NodeOutcome> future : new ArrayList<>(running.values())) if (!future.isDone()) future.cancel(true);
    running.clear();
  }

  private static void sleepQuietly(long millis) {
    try { Thread.sleep(millis); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
  }

  private static int intValue(Object value, int fallback) {
    if (value instanceof Number number) return number.intValue();
    try { return value == null ? fallback : Integer.parseInt(String.valueOf(value)); }
    catch (Exception ex) { return fallback; }
  }

  private static Thread daemon(Runnable runnable, String name) {
    Thread thread = new Thread(runnable, name);
    thread.setDaemon(true);
    return thread;
  }

  @PreDestroy public void shutdown() {
    runs.values().forEach(control -> { synchronized (control) { control.cancelled = true; control.notifyAll(); } });
    executor.shutdownNow();
    nodeExecutor.shutdownNow();
  }

  private static final class Control {
    volatile boolean paused;
    volatile boolean blocked;
    volatile boolean cancelled;
    volatile boolean finished;
    volatile String retryFromNodeKey;
    final ConcurrentMap<UUID, Signal> decisions = new ConcurrentHashMap<>();
  }

  private record Signal(UUID approvalId, String decision, String feedbackTargetNodeKey, String feedback) {}
  private record NodeOutcome(String key, String status, Map<String,Object> output, String targetNodeKey) {}
}

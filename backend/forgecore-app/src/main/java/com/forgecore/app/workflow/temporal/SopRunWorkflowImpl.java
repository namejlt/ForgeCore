package com.forgecore.app.workflow.temporal;

import com.forgecore.domain.workflow.WorkflowEdge;
import com.forgecore.domain.workflow.WorkflowSemantics;
import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Async;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;
import java.time.Duration;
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

public class SopRunWorkflowImpl implements SopRunWorkflow {
  private RunWorkflowState status = new RunWorkflowState("created", null, null);
  private boolean paused;
  private boolean blocked;
  private boolean cancelled;
  private ApprovalSignal decision;
  private String retryFromNodeKey;

  @Override
  public void run(RunWorkflowInput input) {
    SopActivities activities = Workflow.newActivityStub(SopActivities.class, ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofMinutes(30)).build());
    SopActivities.WorkflowSnapshot snapshot = activities.loadRunSnapshot(input.organizationId(), input.runId());
    List<SopActivities.NodeTask> nodes = snapshot.nodes();
    List<SopActivities.Edge> edges = snapshot.edges() == null ? List.of() : snapshot.edges();
    Map<String, SopActivities.NodeTask> nodeByKey = new LinkedHashMap<>();
    for (SopActivities.NodeTask node : nodes) nodeByKey.put(node.key(), node);
    Map<String, Map<String,Object>> outputs = new HashMap<>();
    Map<String, String> states = new HashMap<>();
    Set<String> resolved = new HashSet<>();
    for (SopActivities.NodeTask node : nodes) states.put(node.key(), "pending");
    Map<String, Integer> gateRuns = new HashMap<>();
    status = new RunWorkflowState("running", null, null);

    while (true) {
      if (cancelled) { cancelRun(activities, input, null, null); return; }
      if (!waitRunnable(activities, input, null)) return;
      boolean progress = false;
      for (SopActivities.NodeTask node : nodes) {
        if (resolved.contains(node.key())) continue;
        List<SopActivities.Edge> incomingEdges = edges.stream().filter(edge -> Objects.equals(edge.toKey(), node.key())).toList();
        if (incomingEdges.stream().anyMatch(edge -> !resolved.contains(edge.fromKey()))) continue;
        List<WorkflowEdge> incoming = incomingEdges.stream().map(edge -> new WorkflowEdge(edge.fromKey(), edge.toKey(), edge.condition())).toList();
        String joinRule = node.config() == null ? WorkflowSemantics.JOIN_ALL_SUCCESS : String.valueOf(node.config().getOrDefault("joinRule", WorkflowSemantics.JOIN_ALL_SUCCESS));
        if (!WorkflowSemantics.shouldExecute(incoming, outputs, resolved, joinRule)) {
          activities.recordNodeSkipped(input.organizationId(), node);
          states.put(node.key(), "skipped");
          resolved.add(node.key());
          progress = true;
        }
      }
      if (progress) continue;
      List<SopActivities.NodeTask> readyNonGates = new ArrayList<>();
      SopActivities.NodeTask readyGate = null;
      for (SopActivities.NodeTask node : nodes) {
        if (resolved.contains(node.key())) continue;
        List<SopActivities.Edge> incoming = edges.stream().filter(edge -> Objects.equals(edge.toKey(), node.key())).toList();
        if (incoming.stream().anyMatch(edge -> !resolved.contains(edge.fromKey()))) continue;
        if ("human_gate".equalsIgnoreCase(node.type())) { if (readyGate == null) readyGate = node; }
        else readyNonGates.add(node);
      }
      if (!readyNonGates.isEmpty()) {
        List<SopActivities.NodeTask> batch = List.copyOf(readyNonGates);
        List<Promise<SopActivities.NodeResult>> promises = new ArrayList<>();
        for (SopActivities.NodeTask node : batch) {
          states.put(node.key(), "running");
          promises.add(Async.function(() -> executeNodeWithRetries(activities, input.organizationId(), input.runId(), node)));
        }
        Promise.allOf(promises.toArray(new Promise[0])).get();
        if (cancelled) { cancelRun(activities, input, null, null); return; }
        List<String> failed = new ArrayList<>();
        for (int i = 0; i < batch.size(); i++) {
          SopActivities.NodeTask node = batch.get(i);
          SopActivities.NodeResult result = promises.get(i).get();
          if (result != null && "succeeded".equals(result.status())) {
            outputs.put(node.key(), result.output() == null ? Map.of() : result.output());
            states.put(node.key(), "succeeded");
            resolved.add(node.key());
          } else {
            states.put(node.key(), "failed");
            failed.add(node.key());
          }
        }
        if (!failed.isEmpty()) {
          String key = failed.getFirst();
          status = new RunWorkflowState("blocked", key, null);
          activities.updateRunStatus(input.organizationId(), input.runId(), "blocked", key);
          if (!awaitResumeOrCancel(activities, input, key, null)) return;
          if (!handleResumeRewind(activities, input, nodes, edges, states, outputs, resolved, failed)) return;
          continue;
        }
        continue;
      }
      if (readyGate != null) {
        if (!handleGate(activities, input, nodes, edges, states, outputs, resolved, gateRuns, readyGate)) return;
        continue;
      }
      boolean allResolved = resolved.size() >= nodeByKey.size();
      if (!allResolved) {
        status = new RunWorkflowState("failed", null, null);
        activities.updateRunStatus(input.organizationId(), input.runId(), "failed", null);
        return;
      }
      String endKey = nodes.stream().filter(node -> "end".equalsIgnoreCase(node.type())).map(SopActivities.NodeTask::key).findFirst().orElse(null);
      if (endKey != null && !"succeeded".equals(states.get(endKey))) {
        status = new RunWorkflowState("blocked", endKey, null);
        activities.updateRunStatus(input.organizationId(), input.runId(), "blocked", endKey);
        return;
      }
      if (!waitRunnable(activities, input, null)) return;
      status = new RunWorkflowState("completed", null, null);
      activities.updateRunStatus(input.organizationId(), input.runId(), "completed", null);
      return;
    }
  }

  private SopActivities.NodeResult executeNodeWithRetries(SopActivities activities, UUID org, UUID runId, SopActivities.NodeTask node) {
    int maxAttempts = Math.max(1, intValue(node.config() == null ? null : node.config().get("maxAttempts"), 1));
    SopActivities.NodeResult result = null;
    for (int attempt = 1; attempt <= maxAttempts; attempt++) {
      activities.updateRunStatus(org, runId, "running", node.key());
      result = activities.executeNode(org, node);
      if (result != null && "succeeded".equals(result.status())) return result;
      if (cancelled) break;
    }
    return result;
  }

  private boolean handleGate(
      SopActivities activities,
      RunWorkflowInput input,
      List<SopActivities.NodeTask> nodes,
      List<SopActivities.Edge> edges,
      Map<String,String> states,
      Map<String,Map<String,Object>> outputs,
      Set<String> resolved,
      Map<String,Integer> gateRuns,
      SopActivities.NodeTask node) {
    int iteration = gateRuns.merge(node.key(), 1, Integer::sum) - 1;
    String approvalCode = String.valueOf(node.config().getOrDefault("approvalCode", node.key().toUpperCase(java.util.Locale.ROOT)));
    String approvalType = String.valueOf(node.config().getOrDefault("approvalType", "business"));
    UUID approvalId = activities.createApproval(input.organizationId(), input.runId(), node.key(), approvalCode, approvalType, iteration);
    status = new RunWorkflowState("waiting_approval", node.key(), approvalId);
    activities.updateRunStatus(input.organizationId(), input.runId(), "waiting_approval", node.key());
    while (true) {
      ApprovalSignal signal = awaitDecision(approvalId);
      if (signal == null) { cancelRun(activities, input, node.key(), approvalId); return false; }
      String value = signal.decision() == null ? "" : signal.decision();
      if ("provide_information".equals(value) || "escalate".equals(value)) continue;
      if ("cancel".equals(value)) { cancelRun(activities, input, node.key(), approvalId); return false; }
      if ("approve".equals(value) || "approve_with_changes".equals(value)) {
        outputs.put(node.key(), Map.of("decision", value, "status", "approved", "summary", "Approval completed"));
        states.put(node.key(), "succeeded");
        resolved.add(node.key());
        decision = null;
        status = new RunWorkflowState("running", node.key(), approvalId);
        activities.updateRunStatus(input.organizationId(), input.runId(), "running", node.key());
        return true;
      }
      if ("request_changes".equals(value)) {
        String target = signal.feedbackTargetNodeKey();
        Set<String> rewind = rewindSubgraph(nodes, edges, states, outputs, resolved, target);
        if (rewind == null) {
          states.put(node.key(), "blocked");
          status = new RunWorkflowState("blocked", node.key(), approvalId);
          activities.updateRunStatus(input.organizationId(), input.runId(), "blocked", node.key());
          if (!awaitResumeOrCancel(activities, input, node.key(), approvalId)) return false;
          return handleResumeRewind(activities, input, nodes, edges, states, outputs, resolved, List.of(node.key()));
        }
        activities.recordNodeFeedback(input.organizationId(), input.runId(), target, signal.feedback());
        activities.resetNodeExecutions(input.organizationId(), input.runId(), new ArrayList<>(rewind));
        decision = null;
        status = new RunWorkflowState("running", target, approvalId);
        activities.updateRunStatus(input.organizationId(), input.runId(), "running", target);
        return true;
      }
      states.put(node.key(), "blocked");
      status = new RunWorkflowState("blocked", node.key(), approvalId);
      activities.updateRunStatus(input.organizationId(), input.runId(), "blocked", node.key());
      if (!awaitResumeOrCancel(activities, input, node.key(), approvalId)) return false;
      decision = null;
      return handleResumeRewind(activities, input, nodes, edges, states, outputs, resolved, List.of(node.key()));
    }
  }

  private boolean handleResumeRewind(
      SopActivities activities,
      RunWorkflowInput input,
      List<SopActivities.NodeTask> nodes,
      List<SopActivities.Edge> edges,
      Map<String,String> states,
      Map<String,Map<String,Object>> outputs,
      Set<String> resolved,
      List<String> fallbackNodes) {
    String retryFrom = retryFromNodeKey;
    retryFromNodeKey = null;
    Set<String> reset;
    if (retryFrom != null && !retryFrom.isBlank()) {
      reset = rewindSubgraph(nodes, edges, states, outputs, resolved, retryFrom);
      if (reset == null) reset = new LinkedHashSet<>(fallbackNodes);
    } else {
      reset = new LinkedHashSet<>(fallbackNodes);
      for (String key : reset) { states.put(key, "pending"); outputs.remove(key); resolved.remove(key); }
    }
    activities.resetNodeExecutions(input.organizationId(), input.runId(), new ArrayList<>(reset));
    status = new RunWorkflowState("running", retryFrom, null);
    activities.updateRunStatus(input.organizationId(), input.runId(), "running", retryFrom);
    return true;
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
    for (String key : keys) { states.put(key, "pending"); outputs.remove(key); resolved.remove(key); }
    return keys;
  }

  private ApprovalSignal awaitDecision(UUID approvalId) {
    while (true) {
      Workflow.await(() -> cancelled || (decision != null && approvalId.equals(decision.approvalId())));
      if (cancelled) return null;
      String value = decision.decision() == null ? "" : decision.decision();
      if ("provide_information".equals(value) || "escalate".equals(value)) { decision = null; continue; }
      return decision;
    }
  }

  private boolean waitRunnable(SopActivities activities, RunWorkflowInput input, String nodeKey) {
    Workflow.await(() -> !paused || cancelled);
    if (cancelled) { cancelRun(activities, input, nodeKey, null); return false; }
    return true;
  }

  private boolean awaitResumeOrCancel(SopActivities activities, RunWorkflowInput input, String nodeKey, UUID approvalId) {
    blocked = true;
    Workflow.await(() -> !blocked || cancelled);
    if (cancelled) { cancelRun(activities, input, nodeKey, approvalId); return false; }
    return true;
  }

  private void cancelRun(SopActivities activities, RunWorkflowInput input, String nodeKey, UUID approvalId) {
    status = new RunWorkflowState("cancelled", nodeKey, approvalId);
    activities.updateRunStatus(input.organizationId(), input.runId(), "cancelled", nodeKey);
  }

  private static int intValue(Object value, int fallback) {
    if (value instanceof Number number) return number.intValue();
    try { return value == null ? fallback : Integer.parseInt(String.valueOf(value)); }
    catch (Exception ex) { return fallback; }
  }

  @Override public void approvalDecided(ApprovalSignal signal) { if (signal != null) this.decision = signal; }
  @Override public void pause() { paused = true; }
  @Override public void resume() { paused = false; blocked = false; }
  @Override public void cancel() { cancelled = true; }
  @Override public void retryFromNode(String nodeKey) { retryFromNodeKey = nodeKey; blocked = false; paused = false; }
  @Override public RunWorkflowState state() { return status; }
}

package com.forgecore.app.outbox;
import com.forgecore.app.workflow.temporal.SopActivities;
import com.forgecore.app.workflow.temporal.SopActivitiesImpl;
import jakarta.annotation.PreDestroy;
import java.util.*;
import java.util.concurrent.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
@Component @ConditionalOnProperty(name="forgecore.local-runtime.enabled", havingValue="true")
public class LocalWorkflowStarter implements WorkflowStarter {
  private static final Logger log = LoggerFactory.getLogger(LocalWorkflowStarter.class);
  private final SopActivitiesImpl activities;
  private final ExecutorService executor = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r, "forgecore-local-workflow"); t.setDaemon(true); return t; });
  private final ConcurrentMap<UUID, Control> runs = new ConcurrentHashMap<>();
  public LocalWorkflowStarter(SopActivitiesImpl activities) { this.activities = activities; }
  @Override public void startRun(UUID organizationId, UUID runId, UUID workflowVersionId, Map<String,Object> input) { Control control = new Control(); if (runs.putIfAbsent(runId, control) != null) return; executor.submit(() -> execute(control, organizationId, runId)); }
  @Override public void signalApproval(UUID organizationId, UUID runId, UUID approvalId, String decision, String feedbackTargetNodeKey, String feedback) { Control control = runs.get(runId); if (control != null) { synchronized (control) { control.decision = new Signal(approvalId, decision, feedbackTargetNodeKey, feedback); control.notifyAll(); } } }
  @Override public void pause(UUID organizationId, UUID runId) { Control control = runs.get(runId); if (control != null) synchronized (control) { control.paused = true; control.notifyAll(); } }
  @Override public void resume(UUID organizationId, UUID runId) { Control control = runs.get(runId); if (control != null) synchronized (control) { control.paused = false; control.blocked = false; control.notifyAll(); } }
  @Override public void cancel(UUID organizationId, UUID runId) { Control control = runs.get(runId); if (control != null) synchronized (control) { control.cancelled = true; control.notifyAll(); } }
  private void execute(Control control, UUID org, UUID runId) {
    try {
      SopActivities.WorkflowSnapshot snapshot = activities.loadRunSnapshot(org, runId); List<SopActivities.NodeTask> nodes = snapshot.nodes(); List<SopActivities.Edge> edges = snapshot.edges() == null ? List.of() : snapshot.edges(); boolean hasEdges = !edges.isEmpty(); Map<String,Map<String,Object>> outputs = new HashMap<>(); Map<String,Integer> gateRuns = new HashMap<>();
      outer: for (int i = 0; i < nodes.size(); i++) {
        SopActivities.NodeTask node = nodes.get(i); if (!shouldExecute(node, edges, outputs, hasEdges)) continue; if (!waitRunnable(control, org, runId, node.key())) return;
        activities.updateRunStatus(org, runId, "running", node.key());
        if ("human_gate".equalsIgnoreCase(node.type())) {
          int iteration = gateRuns.merge(node.key(), 1, Integer::sum) - 1; String approvalCode = String.valueOf(node.config().getOrDefault("approvalCode", node.key().toUpperCase(Locale.ROOT))); String approvalType = String.valueOf(node.config().getOrDefault("approvalType", "business")); UUID approvalId = activities.createApproval(org, runId, node.key(), approvalCode, approvalType, iteration);
          synchronized (control) { control.decision = null; control.pendingApproval = approvalId; } activities.updateRunStatus(org, runId, "waiting_approval", node.key());
          while (true) {
            Signal resolved = awaitDecision(control, approvalId); if (resolved == null) { activities.updateRunStatus(org, runId, "cancelled", node.key()); return; }
            String value = resolved.decision == null ? "" : resolved.decision;
            if ("provide_information".equals(value) || "escalate".equals(value)) continue;
            if ("cancel".equals(value)) { activities.updateRunStatus(org, runId, "cancelled", node.key()); return; }
            if ("approve".equals(value) || "approve_with_changes".equals(value)) { outputs.put(node.key(), Map.of("decision", value, "status", "approved")); activities.updateRunStatus(org, runId, "running", node.key()); continue outer; }
            if ("request_changes".equals(value)) { int target = indexOf(nodes, resolved.feedbackTargetNodeKey); if (target < 0 || target >= i) { activities.updateRunStatus(org, runId, "blocked", node.key()); return; } activities.recordNodeFeedback(org, runId, resolved.feedbackTargetNodeKey, resolved.feedback); clearOutputs(nodes, target, outputs); i = target - 1; activities.updateRunStatus(org, runId, "running", resolved.feedbackTargetNodeKey); continue outer; }
            if ("reject".equals(value)) { activities.updateRunStatus(org, runId, "blocked", node.key()); if (!awaitResume(control, org, runId, node.key())) return; synchronized (control) { control.decision = null; } outputs.remove(node.key()); i = i - 1; continue outer; }
            activities.updateRunStatus(org, runId, "blocked", node.key()); return;
          }
        } else {
          SopActivities.NodeResult result = activities.executeNode(org, node);
          if (control.cancelled) { activities.updateRunStatus(org, runId, "cancelled", node.key()); return; }
          if (result == null || !"succeeded".equals(result.status())) { activities.updateRunStatus(org, runId, "blocked", node.key()); if (!awaitResume(control, org, runId, node.key())) return; i = i - 1; continue; }
          outputs.put(node.key(), result.output() == null ? Map.of() : result.output());
        }
      }
      boolean hasEnd = nodes.stream().anyMatch(n -> "end".equalsIgnoreCase(n.type())); boolean endExecuted = nodes.stream().anyMatch(n -> "end".equalsIgnoreCase(n.type()) && outputs.containsKey(n.key())); if (hasEdges && hasEnd && !endExecuted) { activities.updateRunStatus(org, runId, "blocked", null); return; }
      if (!waitRunnable(control, org, runId, null)) return; activities.updateRunStatus(org, runId, "completed", null);
    } catch (Exception ex) { log.warn("Local SOP run {} failed: {}", runId, ex.getMessage()); try { activities.updateRunStatus(org, runId, "failed", null); } catch (Exception ignored) {} }
    finally { runs.remove(runId, control); synchronized (control) { control.finished = true; control.notifyAll(); } }
  }
  private boolean waitRunnable(Control control, UUID org, UUID runId, String nodeKey) throws InterruptedException { synchronized (control) { while (control.paused && !control.cancelled) control.wait(1000); if (control.cancelled) { activities.updateRunStatus(org, runId, "cancelled", nodeKey); return false; } return true; } }
  private boolean awaitResume(Control control, UUID org, UUID runId, String nodeKey) throws InterruptedException { synchronized (control) { control.blocked = true; while (control.blocked && !control.cancelled) control.wait(1000); if (control.cancelled) { activities.updateRunStatus(org, runId, "cancelled", nodeKey); return false; } return true; } }
  private Signal awaitDecision(Control control, UUID approvalId) throws InterruptedException { synchronized (control) { while (!control.cancelled && (control.decision == null || !approvalId.equals(control.decision.approvalId))) control.wait(1000); if (control.cancelled) return null; Signal signal = control.decision; control.decision = null; return signal; } }
  private static boolean shouldExecute(SopActivities.NodeTask node, List<SopActivities.Edge> edges, Map<String,Map<String,Object>> outputs, boolean hasEdges) { if (!hasEdges) return true; if ("start".equalsIgnoreCase(node.type())) return true; List<SopActivities.Edge> incoming = edges.stream().filter(e -> Objects.equals(e.toKey(), node.key())).toList(); if (incoming.isEmpty()) return true; for (SopActivities.Edge edge : incoming) if (matches(edge.condition(), outputs.get(edge.fromKey()))) return true; return false; }
  private static boolean matches(String condition, Map<String,Object> output) { if (condition == null || condition.isBlank()) return true; String expression = condition.trim(); int op = expression.indexOf("=="); if (op > 0) { String key = expression.substring(0, op).trim(); String expected = expression.substring(op + 2).trim().replace("\"", "").replace("'", ""); Object actual = output == null ? null : output.get(key); return actual != null && String.valueOf(actual).equalsIgnoreCase(expected); } if (output == null) return false; Object value = output.get(expression); return value instanceof Boolean b ? b : value != null; }
  private static void clearOutputs(List<SopActivities.NodeTask> nodes, int fromIndex, Map<String,Map<String,Object>> outputs) { for (int i = fromIndex; i < nodes.size(); i++) outputs.remove(nodes.get(i).key()); }
  private static int indexOf(List<SopActivities.NodeTask> nodes, String key) { for (int i = 0; i < nodes.size(); i++) if (Objects.equals(nodes.get(i).key(), key)) return i; return -1; }
  @PreDestroy public void shutdown() { runs.values().forEach(c -> { synchronized (c) { c.cancelled = true; c.notifyAll(); } }); executor.shutdownNow(); }
  private static final class Control { boolean paused; boolean blocked; boolean cancelled; boolean finished; Signal decision; UUID pendingApproval; }
  private record Signal(UUID approvalId, String decision, String feedbackTargetNodeKey, String feedback) {}
}

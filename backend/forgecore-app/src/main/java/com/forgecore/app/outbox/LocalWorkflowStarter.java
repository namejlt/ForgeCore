package com.forgecore.app.outbox;

import com.forgecore.app.workflow.temporal.SopActivities;
import com.forgecore.app.workflow.temporal.SopActivitiesImpl;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "forgecore.local-runtime.enabled", havingValue = "true")
public class LocalWorkflowStarter implements WorkflowStarter {
  private static final Logger log = LoggerFactory.getLogger(LocalWorkflowStarter.class);
  private final SopActivitiesImpl activities;
  private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
    Thread thread = new Thread(runnable, "forgecore-local-workflow");
    thread.setDaemon(true);
    return thread;
  });
  private final ConcurrentMap<UUID, Control> runs = new ConcurrentHashMap<>();

  public LocalWorkflowStarter(SopActivitiesImpl activities) {
    this.activities = activities;
  }

  @Override
  public void startRun(UUID organizationId, UUID runId, UUID workflowVersionId, Map<String,Object> input) {
    Control control = new Control();
    if (runs.putIfAbsent(runId, control) != null) return;
    executor.submit(() -> execute(control, organizationId, runId));
  }

  @Override
  public void signalApproval(UUID organizationId, UUID runId, UUID approvalId, String decision, String feedbackTargetNodeKey, String feedback) {
    Control control = runs.get(runId);
    if (control == null) { startResume(organizationId, runId); control = runs.get(runId); }
    if (control != null) {
      synchronized (control) {
        control.decision = new Signal(approvalId, decision, feedbackTargetNodeKey, feedback);
        control.notifyAll();
      }
    }
  }

  @Override
  public void pause(UUID organizationId, UUID runId) {
    Control control = runs.get(runId);
    if (control != null) synchronized (control) {
      control.paused = true;
      control.notifyAll();
    }
  }

  @Override
  public void resume(UUID organizationId, UUID runId) {
    Control control = runs.get(runId);
    if (control == null) { startResume(organizationId, runId); control = runs.get(runId); }
    if (control != null) synchronized (control) {
      control.paused = false;
      control.blocked = false;
      control.notifyAll();
    }
  }

  private void startResume(UUID organizationId, UUID runId) {
    Control control = new Control();
    if (runs.putIfAbsent(runId, control) != null) return;
    executor.submit(() -> execute(control, organizationId, runId));
  }

  @Override
  public void cancel(UUID organizationId, UUID runId) {
    Control control = runs.get(runId);
    if (control != null) synchronized (control) {
      control.cancelled = true;
      control.notifyAll();
    }
  }

  private void execute(Control control, UUID org, UUID runId) {
    try {
      SopActivitiesImpl.ResumeState resumeState = activities.loadResumeState(org, runId);
      if (Set.of("completed", "cancelled", "failed", "terminated").contains(resumeState.runStatus())) return;
      SopActivities.WorkflowSnapshot snapshot = activities.loadRunSnapshot(org, runId);
      List<SopActivities.NodeTask> nodes = snapshot.nodes();
      List<SopActivities.Edge> edges = snapshot.edges() == null ? List.of() : snapshot.edges();
      boolean hasEdges = !edges.isEmpty();
      Map<String,Map<String,Object>> outputs = new HashMap<>(resumeState.outputs());
      Set<String> processed = new HashSet<>();
      resumeState.statuses().forEach((key, status) -> { if ("succeeded".equals(status) || "skipped".equals(status)) processed.add(key); });
      Set<String> reworkedKeys = new HashSet<>();
      Map<String,Integer> gateRuns = new HashMap<>();
      outer:
      for (int i = 0; i < nodes.size(); i++) {
        SopActivities.NodeTask node = nodes.get(i);
        String existingStatus = resumeState.statuses().get(node.key());
        if (!reworkedKeys.contains(node.key()) && ("succeeded".equals(existingStatus) || "skipped".equals(existingStatus))) {
          processed.add(node.key());
          continue;
        }
        if (hasEdges && !"start".equalsIgnoreCase(node.type()) && !isReady(node, edges, outputs, processed)) {
          activities.recordNodeSkipped(org, node);
          processed.add(node.key());
          continue;
        }
        if (!waitRunnable(control, org, runId, node.key())) return;
        activities.updateRunStatus(org, runId, "running", node.key());
        if ("human_gate".equalsIgnoreCase(node.type())) {
          int iteration = gateRuns.merge(node.key(), 1, Integer::sum) - 1;
          String approvalCode = String.valueOf(node.config().getOrDefault("approvalCode", node.key().toUpperCase(java.util.Locale.ROOT)));
          String approvalType = String.valueOf(node.config().getOrDefault("approvalType", "business"));
          UUID approvalId = activities.createApproval(org, runId, node.key(), approvalCode, approvalType, iteration);
          synchronized (control) {
            control.decision = null;
            control.pendingApproval = approvalId;
          }
          activities.updateRunStatus(org, runId, "waiting_approval", node.key());
          while (true) {
            Signal resolved = awaitDecision(control, approvalId);
            if (resolved == null) {
              activities.updateRunStatus(org, runId, "cancelled", node.key());
              return;
            }
            String value = resolved.decision == null ? "" : resolved.decision;
            if ("provide_information".equals(value) || "escalate".equals(value)) continue;
            if ("cancel".equals(value)) {
              activities.updateRunStatus(org, runId, "cancelled", node.key());
              return;
            }
            if ("approve".equals(value) || "approve_with_changes".equals(value)) {
              outputs.put(node.key(), Map.of("decision", value, "status", "approved", "summary", "Approval completed"));
              processed.add(node.key());
              activities.updateRunStatus(org, runId, "running", node.key());
              continue outer;
            }
            if ("request_changes".equals(value)) {
              int target = indexOf(nodes, resolved.feedbackTargetNodeKey);
              if (target < 0 || target >= i) {
                activities.updateRunStatus(org, runId, "blocked", node.key());
                return;
              }
              activities.recordNodeFeedback(org, runId, resolved.feedbackTargetNodeKey, resolved.feedback);
              clearOutputs(nodes, target, outputs, processed);
              for (int reworkIndex = target; reworkIndex < nodes.size(); reworkIndex++) reworkedKeys.add(nodes.get(reworkIndex).key());
              i = target - 1;
              activities.updateRunStatus(org, runId, "running", resolved.feedbackTargetNodeKey);
              continue outer;
            }
            if ("reject".equals(value)) {
              activities.updateRunStatus(org, runId, "blocked", node.key());
              if (!awaitResume(control, org, runId, node.key())) return;
              synchronized (control) { control.decision = null; }
              outputs.remove(node.key());
              processed.remove(node.key());
              reworkedKeys.add(node.key());
              i = i - 1;
              continue outer;
            }
            activities.updateRunStatus(org, runId, "blocked", node.key());
            return;
          }
        } else {
          int maxAttempts = Math.max(1, intValue(node.config().get("maxAttempts"), 1));
          boolean completed = false;
          for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            SopActivities.NodeResult result = activities.executeNode(org, node);
            if (control.cancelled) {
              activities.updateRunStatus(org, runId, "cancelled", node.key());
              return;
            }
            if (result != null && "succeeded".equals(result.status())) {
              outputs.put(node.key(), result.output() == null ? Map.of() : result.output());
              processed.add(node.key());
              completed = true;
              break;
            }
            if (attempt < maxAttempts) continue;
            activities.updateRunStatus(org, runId, "blocked", node.key());
            if (!awaitResume(control, org, runId, node.key())) return;
            i = i - 1;
            continue outer;
          }
          if (!completed) {
            activities.updateRunStatus(org, runId, "blocked", node.key());
            return;
          }
        }
      }
      boolean hasEnd = nodes.stream().anyMatch(node -> "end".equalsIgnoreCase(node.type()));
      boolean endExecuted = nodes.stream().anyMatch(node -> "end".equalsIgnoreCase(node.type()) && processed.contains(node.key()));
      if (hasEdges && hasEnd && !endExecuted) {
        activities.updateRunStatus(org, runId, "blocked", null);
        return;
      }
      if (!waitRunnable(control, org, runId, null)) return;
      activities.updateRunStatus(org, runId, "completed", null);
    } catch (Exception ex) {
      log.warn("Local SOP run {} failed: {}", runId, ex.getMessage());
      try { activities.updateRunStatus(org, runId, "failed", null); } catch (Exception ignored) {}
    } finally {
      runs.remove(runId, control);
      synchronized (control) {
        control.finished = true;
        control.notifyAll();
      }
    }
  }

  private boolean waitRunnable(Control control, UUID org, UUID runId, String nodeKey) throws InterruptedException {
    synchronized (control) {
      while (control.paused && !control.cancelled) control.wait(1000);
      if (control.cancelled) {
        activities.updateRunStatus(org, runId, "cancelled", nodeKey);
        return false;
      }
      return true;
    }
  }

  private boolean awaitResume(Control control, UUID org, UUID runId, String nodeKey) throws InterruptedException {
    synchronized (control) {
      control.blocked = true;
      while (control.blocked && !control.cancelled) control.wait(1000);
      if (control.cancelled) {
        activities.updateRunStatus(org, runId, "cancelled", nodeKey);
        return false;
      }
      return true;
    }
  }

  private Signal awaitDecision(Control control, UUID approvalId) throws InterruptedException {
    synchronized (control) {
      while (!control.cancelled && (control.decision == null || !approvalId.equals(control.decision.approvalId))) control.wait(1000);
      if (control.cancelled) return null;
      Signal signal = control.decision;
      control.decision = null;
      return signal;
    }
  }

  private static boolean isReady(SopActivities.NodeTask node, List<SopActivities.Edge> edges, Map<String,Map<String,Object>> outputs, Set<String> processed) {
    List<SopActivities.Edge> incoming = new ArrayList<>();
    for (SopActivities.Edge edge : edges) if (Objects.equals(edge.toKey(), node.key())) incoming.add(edge);
    if (incoming.isEmpty()) return true;
    boolean anySelected = false;
    boolean allSelected = true;
    for (SopActivities.Edge edge : incoming) {
      if (!processed.contains(edge.fromKey())) return false;
      boolean selected = outputs.containsKey(edge.fromKey()) && matches(edge.condition(), outputs.get(edge.fromKey()));
      if (selected) anySelected = true;
      else allSelected = false;
    }
    String joinRule = node.config() == null ? "all_success" : String.valueOf(node.config().getOrDefault("joinRule", "all_success"));
    return "none_failed_min_one_success".equalsIgnoreCase(joinRule) ? anySelected : allSelected;
  }

  private static boolean matches(String condition, Map<String,Object> output) {
    if (condition == null || condition.isBlank()) return true;
    String expression = condition.trim();
    int notEquals = expression.indexOf("!=");
    if (notEquals > 0) {
      String key = expression.substring(0, notEquals).trim();
      String expected = expression.substring(notEquals + 2).trim().replace("\"", "").replace("'", "");
      Object actual = output == null ? null : output.get(key);
      return actual == null || !String.valueOf(actual).equalsIgnoreCase(expected);
    }
    int eq = expression.indexOf("==");
    if (eq > 0) {
      String key = expression.substring(0, eq).trim();
      String expected = expression.substring(eq + 2).trim().replace("\"", "").replace("'", "");
      Object actual = output == null ? null : output.get(key);
      return actual != null && String.valueOf(actual).equalsIgnoreCase(expected);
    }
    if (output == null) return false;
    Object value = output.get(expression);
    if (value instanceof Boolean bool) return bool;
    return value != null;
  }

  private static void clearOutputs(List<SopActivities.NodeTask> nodes, int fromIndex, Map<String,Map<String,Object>> outputs, Set<String> processed) {
    for (int i = fromIndex; i < nodes.size(); i++) {
      outputs.remove(nodes.get(i).key());
      processed.remove(nodes.get(i).key());
    }
  }

  private static int indexOf(List<SopActivities.NodeTask> nodes, String key) {
    for (int i = 0; i < nodes.size(); i++) if (Objects.equals(nodes.get(i).key(), key)) return i;
    return -1;
  }

  private static int intValue(Object value, int fallback) {
    if (value instanceof Number number) return number.intValue();
    try { return value == null ? fallback : Integer.parseInt(String.valueOf(value)); }
    catch (Exception ex) { return fallback; }
  }

  @PreDestroy
  public void shutdown() {
    runs.values().forEach(control -> {
      synchronized (control) {
        control.cancelled = true;
        control.notifyAll();
      }
    });
    executor.shutdownNow();
  }

  private static final class Control {
    boolean paused;
    boolean blocked;
    boolean cancelled;
    boolean finished;
    Signal decision;
    UUID pendingApproval;
  }

  private record Signal(UUID approvalId, String decision, String feedbackTargetNodeKey, String feedback) {}
}

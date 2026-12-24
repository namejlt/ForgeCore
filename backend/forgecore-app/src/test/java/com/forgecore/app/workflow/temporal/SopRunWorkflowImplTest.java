package com.forgecore.app.workflow.temporal;
import static org.assertj.core.api.Assertions.*;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
class SopRunWorkflowImplTest {
  @Test void rewindsOnRequestChangesAndWaitsForCorrelatedApproval() throws Exception {
    TestWorkflowEnvironment env = TestWorkflowEnvironment.newInstance();
    try {
      String queue = "sop-test"; Worker worker = env.newWorker(queue); FakeActivities activities = new FakeActivities(); worker.registerWorkflowImplementationTypes(SopRunWorkflowImpl.class); worker.registerActivitiesImplementations(activities); env.start();
      UUID org = UUID.randomUUID(), runId = UUID.randomUUID();
      SopRunWorkflow stub = env.getWorkflowClient().newWorkflowStub(SopRunWorkflow.class, WorkflowOptions.newBuilder().setTaskQueue(queue).setWorkflowId("sop-test-" + runId).build());
      WorkflowClient.start(stub::run, new SopRunWorkflow.RunWorkflowInput(org, runId, UUID.randomUUID(), Map.of()));
      UUID firstApproval = await(() -> activities.approvals.size() >= 1 ? activities.approvals.get(0) : null);
      stub.approvalDecided(new SopRunWorkflow.ApprovalSignal(firstApproval, "request_changes", "agent", "Add acceptance criteria"));
      UUID secondApproval = await(() -> activities.approvals.size() >= 2 ? activities.approvals.get(1) : null);
      assertThat(secondApproval).isNotEqualTo(firstApproval);
      assertThat(activities.feedback).contains("Add acceptance criteria");
      assertThat(activities.executions).isGreaterThanOrEqualTo(2);
      stub.approvalDecided(new SopRunWorkflow.ApprovalSignal(secondApproval, "approve", null, null));
      await(() -> activities.statuses.contains("completed") ? Boolean.TRUE : null);
      assertThat(activities.statuses).contains("waiting_approval", "running", "completed");
    } finally { env.close(); }
  }
  @Test void routesConditionalEdgesWithoutExecutingUnselectedBranch() throws Exception {
    TestWorkflowEnvironment env = TestWorkflowEnvironment.newInstance();
    try {
      String queue = "sop-condition-test"; Worker worker = env.newWorker(queue); FakeActivities activities = new FakeActivities(); activities.branches = true; worker.registerWorkflowImplementationTypes(SopRunWorkflowImpl.class); worker.registerActivitiesImplementations(activities); env.start();
      UUID org = UUID.randomUUID(), runId = UUID.randomUUID();
      SopRunWorkflow stub = env.getWorkflowClient().newWorkflowStub(SopRunWorkflow.class, WorkflowOptions.newBuilder().setTaskQueue(queue).setWorkflowId("sop-condition-test-" + runId).build());
      WorkflowClient.start(stub::run, new SopRunWorkflow.RunWorkflowInput(org, runId, UUID.randomUUID(), Map.of()));
      await(() -> activities.statuses.contains("completed") ? Boolean.TRUE : null);
      assertThat(activities.executedKeys).contains("agent", "branch-a", "end").doesNotContain("branch-b");
    } finally { env.close(); }
  }
  @Test void retriesConfiguredNodeAttemptsBeforeContinuing() throws Exception {
    TestWorkflowEnvironment env = TestWorkflowEnvironment.newInstance();
    try {
      String queue = "sop-retry-test"; Worker worker = env.newWorker(queue); FakeActivities activities = new FakeActivities(); activities.branches = true; activities.failFirstAgentAttempts = 1; worker.registerWorkflowImplementationTypes(SopRunWorkflowImpl.class); worker.registerActivitiesImplementations(activities); env.start();
      UUID org = UUID.randomUUID(), runId = UUID.randomUUID();
      SopRunWorkflow stub = env.getWorkflowClient().newWorkflowStub(SopRunWorkflow.class, WorkflowOptions.newBuilder().setTaskQueue(queue).setWorkflowId("sop-retry-test-" + runId).build());
      WorkflowClient.start(stub::run, new SopRunWorkflow.RunWorkflowInput(org, runId, UUID.randomUUID(), Map.of()));
      await(() -> activities.statuses.contains("completed") ? Boolean.TRUE : null);
      assertThat(activities.agentAttempts).isEqualTo(2);
      assertThat(activities.statuses).doesNotContain("blocked");
    } finally { env.close(); }
  }  private <T> T await(Supplier<T> supplier) throws Exception { long deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos(); while (System.nanoTime() < deadline) { T value = supplier.get(); if (value != null) return value; Thread.sleep(20); } throw new AssertionError("Timed out waiting for workflow condition"); }
  @FunctionalInterface interface Supplier<T> { T get(); }
  static final class FakeActivities implements SopActivities {
    final List<UUID> approvals = new CopyOnWriteArrayList<>(); final List<String> feedback = new CopyOnWriteArrayList<>(); final List<String> statuses = new CopyOnWriteArrayList<>(); final List<String> executedKeys = new CopyOnWriteArrayList<>(); volatile int executions; volatile int agentAttempts; int failFirstAgentAttempts; boolean branches;
    public WorkflowSnapshot loadRunSnapshot(UUID organizationId, UUID runId) { List<NodeTask> nodes = branches ? List.of(new NodeTask(organizationId, runId, "start", "start", null, Map.of()), new NodeTask(organizationId, runId, "agent", "agent", UUID.randomUUID(), Map.of("maxAttempts", 2)), new NodeTask(organizationId, runId, "branch-a", "script", null, Map.of()), new NodeTask(organizationId, runId, "branch-b", "script", null, Map.of()), new NodeTask(organizationId, runId, "end", "end", null, Map.of())) : List.of(new NodeTask(organizationId, runId, "start", "start", null, Map.of()), new NodeTask(organizationId, runId, "agent", "agent", UUID.randomUUID(), Map.of("maxAttempts", 2)), new NodeTask(organizationId, runId, "gate", "human_gate", null, Map.of("approvalCode", "G01", "approvalType", "business")), new NodeTask(organizationId, runId, "end", "end", null, Map.of())); List<Edge> edges = branches ? List.of(new Edge("start", "agent", null), new Edge("agent", "branch-a", "route == A"), new Edge("agent", "branch-b", "route == B"), new Edge("branch-a", "end", null), new Edge("branch-b", "end", null)) : List.of(); return new WorkflowSnapshot(organizationId, runId, nodes, edges); }
    public NodeResult executeNode(UUID organizationId, NodeTask task) { executions++; executedKeys.add(task.key()); if ("agent".equals(task.key())) { int attempt = ++agentAttempts; if (attempt <= failFirstAgentAttempts) return new NodeResult(task.key(), "failed", Map.of("message", "transient failure")); } return new NodeResult(task.key(), "succeeded", "agent".equals(task.key()) ? Map.of("route", "A") : Map.of()); }
    public void recordNodeSkipped(UUID organizationId, NodeTask task) { }
    public UUID createApproval(UUID organizationId, UUID runId, String nodeKey, String approvalCode, String approvalType, int iterationNo) { UUID id = UUID.nameUUIDFromBytes((runId + ":" + nodeKey + ":" + iterationNo).getBytes(java.nio.charset.StandardCharsets.UTF_8)); approvals.add(id); return id; }
    public void recordNodeFeedback(UUID organizationId, UUID runId, String nodeKey, String feedback) { this.feedback.add(feedback); }
    public void updateRunStatus(UUID organizationId, UUID runId, String status, String currentNodeKey) { statuses.add(status); } public void resetNodeExecutions(UUID organizationId, UUID runId, List<String> nodeKeys) {}
  }
}

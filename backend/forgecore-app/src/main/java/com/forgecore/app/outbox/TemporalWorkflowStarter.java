package com.forgecore.app.outbox;
import com.forgecore.app.workflow.temporal.SopRunWorkflow;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.client.*;
import io.temporal.serviceclient.*;
import jakarta.annotation.PreDestroy;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
@Component @ConditionalOnProperty(name="forgecore.temporal.client-enabled", havingValue="true", matchIfMissing=false)
public class TemporalWorkflowStarter implements WorkflowStarter {
  private final WorkflowClient client; private final String taskQueue; private final WorkflowServiceStubs stubs;
  public TemporalWorkflowStarter(@Value("${forgecore.temporal.target:127.0.0.1:7233}") String target, @Value("${forgecore.temporal.namespace:forgecore}") String namespace, @Value("${forgecore.temporal.task-queue:forgecore-sop}") String taskQueue) { this.taskQueue = taskQueue; this.stubs = WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder().setTarget(target).build()); this.client = WorkflowClient.newInstance(stubs, WorkflowClientOptions.newBuilder().setNamespace(namespace).build()); }
  @Override public void startRun(UUID organizationId, UUID runId, UUID workflowVersionId, Map<String,Object> input) { SopRunWorkflow workflow = client.newWorkflowStub(SopRunWorkflow.class, WorkflowOptions.newBuilder().setTaskQueue(taskQueue).setWorkflowId("forgecore-run-" + runId).build()); try { WorkflowClient.start(workflow::run, new SopRunWorkflow.RunWorkflowInput(organizationId, runId, workflowVersionId, input)); } catch (RuntimeException ex) { if (!String.valueOf(ex.getMessage()).toLowerCase(Locale.ROOT).contains("already")) throw ex; } }
  @Override public void signalApproval(UUID organizationId, UUID runId, UUID approvalId, String decision, String feedbackTargetNodeKey, String feedback) { stub(runId).approvalDecided(new SopRunWorkflow.ApprovalSignal(approvalId, decision, feedbackTargetNodeKey, feedback)); }
  @Override public void pause(UUID organizationId, UUID runId) { stub(runId).pause(); }
  @Override public void resume(UUID organizationId, UUID runId) { stub(runId).resume(); }
  @Override public void retry(UUID organizationId, UUID runId, String fromNodeKey) { stub(runId).retryFromNode(fromNodeKey); }
  @Override public void cancel(UUID organizationId, UUID runId) { stub(runId).cancel(); }
  private SopRunWorkflow stub(UUID runId) { return client.newWorkflowStub(SopRunWorkflow.class, "forgecore-run-" + runId); }
  @PreDestroy public void shutdown() { stubs.shutdownNow(); }
}

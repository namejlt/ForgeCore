package com.forgecore.app.workflow.temporal;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
@Component @ConditionalOnProperty(name="forgecore.temporal.worker-enabled", havingValue="true")
public class TemporalWorkerLifecycle implements SmartLifecycle {
  private final String target; private final String namespace; private final String taskQueue; private final SopActivitiesImpl activities; private WorkflowServiceStubs stubs; private WorkerFactory factory; private volatile boolean running;
  public TemporalWorkerLifecycle(@Value("${forgecore.temporal.target:127.0.0.1:7233}") String target, @Value("${forgecore.temporal.namespace:forgecore}") String namespace, @Value("${forgecore.temporal.task-queue:forgecore-sop}") String taskQueue, SopActivitiesImpl activities) { this.target = target; this.namespace = namespace; this.taskQueue = taskQueue; this.activities = activities; }
  @Override public void start() { stubs = WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder().setTarget(target).build()); var client = io.temporal.client.WorkflowClient.newInstance(stubs, WorkflowClientOptions.newBuilder().setNamespace(namespace).build()); factory = WorkerFactory.newInstance(client); Worker worker = factory.newWorker(taskQueue); worker.registerWorkflowImplementationTypes(SopRunWorkflowImpl.class); worker.registerActivitiesImplementations(activities); factory.start(); running = true; }
  @Override public void stop() { running = false; if (factory != null) factory.shutdown(); if (stubs != null) stubs.shutdown(); }
  @Override public boolean isRunning() { return running; }
}

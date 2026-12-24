package com.forgecore.app.outbox;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.forgecore.app.workflow.temporal.SopActivities;
import com.forgecore.app.workflow.temporal.SopActivitiesImpl;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class LocalWorkflowStarterTest {
  @Test
  void resumeSkipsSucceededNodesAndContinuesFromRunningImplementation() {
    SopActivitiesImpl activities = mock(SopActivitiesImpl.class);
    LocalWorkflowStarter starter = new LocalWorkflowStarter(activities);
    UUID org = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    var start = new SopActivities.NodeTask(org, run, "start", "start", null, Map.of());
    var gate = new SopActivities.NodeTask(org, run, "gate", "human_gate", null, Map.of());
    var implement = new SopActivities.NodeTask(org, run, "implement", "agent", UUID.randomUUID(), Map.of());
    var end = new SopActivities.NodeTask(org, run, "end", "end", null, Map.of());
    when(activities.loadResumeState(org, run)).thenReturn(new SopActivitiesImpl.ResumeState(
        "waiting_approval",
        Map.of("start", Map.of("status", "succeeded"), "gate", Map.of("status", "approved")),
        Map.of("start", "succeeded", "gate", "succeeded", "implement", "running")));
    when(activities.loadRunSnapshot(org, run)).thenReturn(new SopActivities.WorkflowSnapshot(
        org,
        run,
        List.of(start, gate, implement, end),
        List.of(
            new SopActivities.Edge("start", "gate", null),
            new SopActivities.Edge("gate", "implement", null),
            new SopActivities.Edge("implement", "end", null))));
    when(activities.executeNode(eq(org), any())).thenReturn(new SopActivities.NodeResult("done", "succeeded", Map.of("summary", "done")));
    try {
      starter.resume(org, run);
      verify(activities, timeout(3000)).updateRunStatus(org, run, "completed", null);
      verify(activities, never()).executeNode(org, start);
      verify(activities, never()).executeNode(org, gate);
      verify(activities, timeout(3000)).executeNode(org, implement);
      verify(activities, timeout(3000)).executeNode(org, end);
    } finally {
      starter.shutdown();
    }
  }
  @Test
  void executesIndependentBranchesConcurrentlyAndJoinsBeforeContinuing() throws Exception {
    SopActivitiesImpl activities = mock(SopActivitiesImpl.class);
    LocalWorkflowStarter starter = new LocalWorkflowStarter(activities);
    UUID org = UUID.randomUUID(), run = UUID.randomUUID();
    var start = new SopActivities.NodeTask(org, run, "start", "start", null, Map.of());
    var left = new SopActivities.NodeTask(org, run, "left", "test", null, Map.of());
    var right = new SopActivities.NodeTask(org, run, "right", "test", null, Map.of());
    var join = new SopActivities.NodeTask(org, run, "join", "test", null, Map.of());
    var end = new SopActivities.NodeTask(org, run, "end", "end", null, Map.of());
    when(activities.loadResumeState(org, run)).thenReturn(new SopActivitiesImpl.ResumeState("running", Map.of(), Map.of()));
    when(activities.loadRunSnapshot(org, run)).thenReturn(new SopActivities.WorkflowSnapshot(org, run,
        List.of(start, left, right, join, end),
        List.of(
            new SopActivities.Edge("start", "left", null),
            new SopActivities.Edge("start", "right", null),
            new SopActivities.Edge("left", "join", null),
            new SopActivities.Edge("right", "join", null),
            new SopActivities.Edge("join", "end", null))));
    CountDownLatch bothStarted = new CountDownLatch(2);
    when(activities.executeNode(eq(org), any())).thenAnswer(invocation -> {
      SopActivities.NodeTask task = invocation.getArgument(1);
      if ("left".equals(task.key()) || "right".equals(task.key())) {
        bothStarted.countDown();
        if (!bothStarted.await(3, TimeUnit.SECONDS)) throw new AssertionError("branches were not scheduled concurrently");
      }
      return new SopActivities.NodeResult(task.key(), "succeeded", Map.of("summary", task.key()));
    });
    try {
      starter.startRun(org, run, UUID.randomUUID(), Map.of());
      verify(activities, timeout(5000)).updateRunStatus(org, run, "completed", null);
      verify(activities).executeNode(org, left);
      verify(activities).executeNode(org, right);
      verify(activities).executeNode(org, join);
    } finally {
      starter.shutdown();
    }
  }}

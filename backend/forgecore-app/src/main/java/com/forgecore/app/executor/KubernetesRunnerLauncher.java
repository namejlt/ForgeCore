package com.forgecore.app.executor;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.runner.RunnerResult;
import com.forgecore.runner.RunnerTask;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="forgecore.executor.mode", havingValue="k8s")
public class KubernetesRunnerLauncher implements RunnerLauncher {
  private static final TypeReference<RunnerResult> RESULT = new TypeReference<>() {};
  private final RunnerJobManifestFactory manifests;
  private final KubernetesJobClient jobs;
  private final ObjectMapper json;
  private final String namespace;
  private final String image;
  private final String secretName;
  private final String workspaceClaim;
  private final Path workspaceRoot;
  private final String cpuRequest;
  private final String memoryRequest;
  private final String cpuLimit;
  private final String memoryLimit;
  private final Duration pollInterval;

  public KubernetesRunnerLauncher(
      RunnerJobManifestFactory manifests,
      KubernetesJobClient jobs,
      ObjectMapper json,
      @Value("${forgecore.executor.k8s.namespace:forgecore}") String namespace,
      @Value("${forgecore.executor.k8s.runner-image:}") String image,
      @Value("${forgecore.executor.k8s.secret-name:}") String secretName,
      @Value("${forgecore.executor.k8s.workspace-claim:}") String workspaceClaim,
      @Value("${forgecore.executor.k8s.require-shared-workspace:false}") boolean requireSharedWorkspace,
      @Value("${forgecore.executor.workspace-root:./.forgecore-data/workspaces}") String workspaceRoot,
      @Value("${forgecore.executor.k8s.cpu-request:500m}") String cpuRequest,
      @Value("${forgecore.executor.k8s.memory-request:1Gi}") String memoryRequest,
      @Value("${forgecore.executor.k8s.cpu-limit:2}") String cpuLimit,
      @Value("${forgecore.executor.k8s.memory-limit:4Gi}") String memoryLimit,
      @Value("${forgecore.executor.k8s.poll-ms:2000}") long pollMs) {
    if (image == null || image.isBlank()) throw new IllegalStateException("forgecore.executor.k8s.runner-image is required in k8s mode");
    if (requireSharedWorkspace && (workspaceClaim == null || workspaceClaim.isBlank())) {
      throw new IllegalStateException("forgecore.executor.k8s.workspace-claim is required when require-shared-workspace=true");
    }
    this.manifests = manifests;
    this.jobs = jobs;
    this.json = json;
    this.namespace = namespace;
    this.image = image;
    this.secretName = secretName == null ? "" : secretName;
    this.workspaceClaim = workspaceClaim == null ? "" : workspaceClaim;
    this.workspaceRoot = Path.of(workspaceRoot).toAbsolutePath().normalize();
    this.cpuRequest = cpuRequest;
    this.memoryRequest = memoryRequest;
    this.cpuLimit = cpuLimit;
    this.memoryLimit = memoryLimit;
    this.pollInterval = Duration.ofMillis(Math.max(500, pollMs));
  }

  @Override
  public RunnerResult launch(RunnerTask task, Duration timeout) {
    String jobName = "forgecore-attempt-" + task.attemptId().toString().replace("-", "");
    try {
      String taskJson;
      try { taskJson = json.writeValueAsString(task); }
      catch (Exception ex) { throw new IllegalStateException("Cannot serialize runner task", ex); }
      String workspaceSubPath = workspaceSubPath(task.workspacePath());
      if (!workspaceClaim.isBlank() && workspaceSubPath.isBlank()) {
        throw new IllegalStateException("Runner workspace is outside forgecore.executor.workspace-root; configure a shared workspace root");
      }
      Map<String,Object> manifest = manifests.build(
          namespace, jobName, image, taskJson, task.attemptId().toString(), task.runId().toString(), secretName,
          workspaceClaim, workspaceSubPath, Math.max(30L, timeout.toSeconds()), cpuRequest, memoryRequest, cpuLimit, memoryLimit);
      jobs.createJob(manifest);
      long deadline = System.nanoTime() + timeout.toNanos();
      while (System.nanoTime() < deadline) {
        KubernetesJobClient.JobStatus status = jobs.status(namespace, jobName);
        if (status.succeeded() || status.failed()) {
          String logs = jobs.podLogs(namespace, jobName);
          if (status.failed()) return new RunnerResult(1, false, task.resumeSessionId(), "", java.util.List.of(), Map.of(), logs);
          return parseResult(logs, task);
        }
        Thread.sleep(pollInterval.toMillis());
      }
      jobs.deleteJob(namespace, jobName);
      return new RunnerResult(124, true, task.resumeSessionId(), "", java.util.List.of(), Map.of(), "Runner job timed out");
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      jobs.deleteJob(namespace, jobName);
      return new RunnerResult(130, false, task.resumeSessionId(), "", java.util.List.of(), Map.of(), "Runner job interrupted");
    } catch (RuntimeException ex) {
      jobs.deleteJob(namespace, jobName);
      throw ex;
    } finally {
      jobs.deleteJob(namespace, jobName);
    }
  }

  private String workspaceSubPath(String workspacePath) {
    try {
      Path workspace = Path.of(workspacePath).toAbsolutePath().normalize();
      if (!workspace.startsWith(workspaceRoot)) return "";
      String relative = workspaceRoot.relativize(workspace).toString().replace('\\', '/');
      return relative.equals(".") ? "" : relative;
    } catch (RuntimeException ex) {
      return "";
    }
  }

  private RunnerResult parseResult(String logs, RunnerTask task) {
    String[] lines = logs == null ? new String[0] : logs.split("\\R");
    for (int i = lines.length - 1; i >= 0; i--) {
      String line = lines[i].trim();
      if (line.startsWith("{") && line.contains("exitCode")) {
        try { return json.readValue(line, RESULT); } catch (Exception ignored) {}
      }
    }
    return new RunnerResult(0, false, task.resumeSessionId(), "", java.util.List.of(), Map.of(), logs == null ? "" : logs);
  }
}

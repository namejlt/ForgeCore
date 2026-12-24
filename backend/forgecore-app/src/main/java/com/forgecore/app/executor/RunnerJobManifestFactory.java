package com.forgecore.app.executor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class RunnerJobManifestFactory {
  public Map<String,Object> build(String namespace, String jobName, String image, String taskJson, String attemptId, String runId, String secretName) {
    return build(namespace, jobName, image, taskJson, attemptId, runId, secretName, "", "", 1800, "500m", "1Gi", "2", "4Gi");
  }

  public Map<String,Object> build(
      String namespace,
      String jobName,
      String image,
      String taskJson,
      String attemptId,
      String runId,
      String secretName,
      String workspaceClaimName,
      String workspaceSubPath,
      long timeoutSeconds,
      String cpuRequest,
      String memoryRequest,
      String cpuLimit,
      String memoryLimit) {
    Map<String,Object> labels = Map.of("app", "forgecore-cli-runner", "forgecore/attempt", attemptId, "forgecore/run", runId);
    List<Map<String,Object>> env = new ArrayList<>();
    env.add(Map.of("name", "FORGECORE_RUNNER_TASK", "value", taskJson));
    env.add(Map.of("name", "FORGECORE_RUNNER_WORKSPACE", "value", "/workspace"));
    env.add(Map.of("name", "FORGECORE_RUNNER_HOME_ROOT", "value", "/tmp/forgecore-runner-home"));
    env.add(Map.of("name", "HOME", "value", "/tmp/forgecore-runner-home"));

    Map<String,Object> container = new LinkedHashMap<>();
    container.put("name", "runner");
    container.put("image", image);
    container.put("imagePullPolicy", "IfNotPresent");
    container.put("env", env);
    container.put("resources", Map.of(
        "requests", Map.of("cpu", cpuRequest, "memory", memoryRequest),
        "limits", Map.of("cpu", cpuLimit, "memory", memoryLimit)));
    container.put("securityContext", Map.of(
        "allowPrivilegeEscalation", false,
        "readOnlyRootFilesystem", true,
        "runAsNonRoot", true,
        "capabilities", Map.of("drop", List.of("ALL"))));
    if (secretName != null && !secretName.isBlank()) container.put("envFrom", List.of(Map.of("secretRef", Map.of("name", secretName))));

    List<Map<String,Object>> mounts = new ArrayList<>();
    Map<String,Object> workspaceMount = new LinkedHashMap<>();
    workspaceMount.put("name", "workspace");
    workspaceMount.put("mountPath", "/workspace");
    if (workspaceClaimName != null && !workspaceClaimName.isBlank() && workspaceSubPath != null && !workspaceSubPath.isBlank()) {
      workspaceMount.put("subPath", workspaceSubPath.replace('\\', '/'));
    }
    mounts.add(workspaceMount);
    mounts.add(Map.of("name", "tmp", "mountPath", "/tmp"));
    container.put("volumeMounts", mounts);

    Map<String,Object> podSpec = new LinkedHashMap<>();
    podSpec.put("restartPolicy", "Never");
    podSpec.put("automountServiceAccountToken", false);
    podSpec.put("serviceAccountName", "forgecore-runner");
    podSpec.put("securityContext", Map.of("runAsNonRoot", true, "seccompProfile", Map.of("type", "RuntimeDefault")));
    podSpec.put("containers", List.of(container));

    List<Map<String,Object>> volumes = new ArrayList<>();
    if (workspaceClaimName != null && !workspaceClaimName.isBlank()) {
      volumes.add(Map.of("name", "workspace", "persistentVolumeClaim", Map.of("claimName", workspaceClaimName)));
    } else {
      volumes.add(Map.of("name", "workspace", "emptyDir", Map.of("sizeLimit", "4Gi")));
    }
    volumes.add(Map.of("name", "tmp", "emptyDir", Map.of("sizeLimit", "1Gi")));
    podSpec.put("volumes", volumes);

    long deadline = Math.max(60L, timeoutSeconds + 60L);
    Map<String,Object> spec = new LinkedHashMap<>();
    spec.put("backoffLimit", 0);
    spec.put("ttlSecondsAfterFinished", 3600);
    spec.put("activeDeadlineSeconds", deadline);
    spec.put("template", Map.of("metadata", Map.of("labels", labels), "spec", podSpec));

    Map<String,Object> metadata = new LinkedHashMap<>();
    metadata.put("name", jobName);
    metadata.put("namespace", namespace);
    metadata.put("labels", labels);
    Map<String,Object> manifest = new LinkedHashMap<>();
    manifest.put("apiVersion", "batch/v1");
    manifest.put("kind", "Job");
    manifest.put("metadata", metadata);
    manifest.put("spec", spec);
    return manifest;
  }
}

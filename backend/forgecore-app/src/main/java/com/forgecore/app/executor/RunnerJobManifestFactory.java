package com.forgecore.app.executor;
import java.util.*;
import org.springframework.stereotype.Component;
@Component
public class RunnerJobManifestFactory {
  public Map<String,Object> build(String namespace, String jobName, String image, String taskJson, String attemptId, String runId, String secretName) {
    Map<String,Object> labels = Map.of("app", "forgecore-cli-runner", "forgecore/attempt", attemptId, "forgecore/run", runId); Map<String,Object> container = new LinkedHashMap<>(); container.put("name", "runner"); container.put("image", image); container.put("imagePullPolicy", "IfNotPresent"); container.put("env", List.of(Map.of("name", "FORGECORE_RUNNER_TASK", "value", taskJson))); container.put("resources", Map.of("requests", Map.of("cpu", "500m", "memory", "1Gi"), "limits", Map.of("cpu", "2", "memory", "4Gi"))); container.put("securityContext", Map.of("allowPrivilegeEscalation", false, "readOnlyRootFilesystem", true, "runAsNonRoot", true, "capabilities", Map.of("drop", List.of("ALL")))); if (secretName != null && !secretName.isBlank()) container.put("envFrom", List.of(Map.of("secretRef", Map.of("name", secretName)))); container.put("volumeMounts", List.of(Map.of("name", "workspace", "mountPath", "/workspace")));
    Map<String,Object> podSpec = new LinkedHashMap<>(); podSpec.put("restartPolicy", "Never"); podSpec.put("automountServiceAccountToken", false); podSpec.put("serviceAccountName", "forgecore-runner"); podSpec.put("securityContext", Map.of("runAsNonRoot", true, "seccompProfile", Map.of("type", "RuntimeDefault"))); podSpec.put("containers", List.of(container)); podSpec.put("volumes", List.of(Map.of("name", "workspace", "emptyDir", Map.of("sizeLimit", "4Gi"))));
    Map<String,Object> spec = new LinkedHashMap<>(); spec.put("backoffLimit", 0); spec.put("ttlSecondsAfterFinished", 3600); spec.put("activeDeadlineSeconds", 1800); spec.put("template", Map.of("metadata", Map.of("labels", labels), "spec", podSpec));
    Map<String,Object> metadata = new LinkedHashMap<>(); metadata.put("name", jobName); metadata.put("namespace", namespace); metadata.put("labels", labels);
    Map<String,Object> manifest = new LinkedHashMap<>(); manifest.put("apiVersion", "batch/v1"); manifest.put("kind", "Job"); manifest.put("metadata", metadata); manifest.put("spec", spec); return manifest;
  }
}

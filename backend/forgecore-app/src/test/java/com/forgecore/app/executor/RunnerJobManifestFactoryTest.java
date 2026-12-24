package com.forgecore.app.executor;
import static org.assertj.core.api.Assertions.assertThat;
import java.util.Map;
import org.junit.jupiter.api.Test;
class RunnerJobManifestFactoryTest {
  @Test void createsHardenedJobWithoutServiceAccountToken() { Map<String,Object> job = new RunnerJobManifestFactory().build("forgecore", "run-1", "registry/forgecore-runner:1", "{}", "attempt-1", "run-1", "codex-secret"); assertThat(job.get("kind")).isEqualTo("Job"); Map<?,?> spec = (Map<?,?>) job.get("spec"); assertThat(spec.get("backoffLimit")).isEqualTo(0); Map<?,?> pod = (Map<?,?>) ((Map<?,?>) spec.get("template")).get("spec"); assertThat(pod.get("automountServiceAccountToken")).isEqualTo(false); Map<?,?> container = (Map<?,?>) ((java.util.List<?>) pod.get("containers")).getFirst(); assertThat(container.get("securityContext").toString()).contains("readOnlyRootFilesystem=true"); }
  @Test void mountsSharedWorkspaceClaimAndRunnerEnvironment() {
    Map<String,Object> job = new RunnerJobManifestFactory().build("forgecore", "run-2", "registry/forgecore-runner:1", "{}", "attempt-2", "run-2", "codex-secret", "workspace-pvc", "org/run-2/workspace", 1200, "250m", "512Mi", "1", "2Gi");
    Map<?,?> spec = (Map<?,?>) job.get("spec");
    assertThat(spec.get("activeDeadlineSeconds")).isEqualTo(1260L);
    Map<?,?> pod = (Map<?,?>) ((Map<?,?>) spec.get("template")).get("spec");
    Map<?,?> container = (Map<?,?>) ((java.util.List<?>) pod.get("containers")).getFirst();
    java.util.List<?> env = (java.util.List<?>) container.get("env");
    assertThat(env).anyMatch(item -> item.toString().contains("FORGECORE_RUNNER_WORKSPACE") && item.toString().contains("/workspace"));
    assertThat(env).anyMatch(item -> item.toString().contains("FORGECORE_RUNNER_HOME_ROOT") && item.toString().contains("/tmp/forgecore-runner-home"));
    java.util.List<?> mounts = (java.util.List<?>) container.get("volumeMounts");
    assertThat(mounts).anyMatch(item -> item.toString().contains("subPath") && item.toString().contains("org/run-2/workspace"));
    assertThat(mounts).anyMatch(item -> item.toString().contains("mountPath") && item.toString().contains("/tmp"));
    java.util.List<?> volumes = (java.util.List<?>) pod.get("volumes");
    assertThat(volumes).anyMatch(item -> item.toString().contains("claimName") && item.toString().contains("workspace-pvc"));
  }}

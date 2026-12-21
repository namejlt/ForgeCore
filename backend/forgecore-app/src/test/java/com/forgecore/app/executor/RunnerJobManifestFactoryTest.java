package com.forgecore.app.executor;
import static org.assertj.core.api.Assertions.assertThat;
import java.util.Map;
import org.junit.jupiter.api.Test;
class RunnerJobManifestFactoryTest {
  @Test void createsHardenedJobWithoutServiceAccountToken() { Map<String,Object> job = new RunnerJobManifestFactory().build("forgecore", "run-1", "registry/forgecore-runner:1", "{}", "attempt-1", "run-1", "codex-secret"); assertThat(job.get("kind")).isEqualTo("Job"); Map<?,?> spec = (Map<?,?>) job.get("spec"); assertThat(spec.get("backoffLimit")).isEqualTo(0); Map<?,?> pod = (Map<?,?>) ((Map<?,?>) spec.get("template")).get("spec"); assertThat(pod.get("automountServiceAccountToken")).isEqualTo(false); Map<?,?> container = (Map<?,?>) ((java.util.List<?>) pod.get("containers")).getFirst(); assertThat(container.get("securityContext").toString()).contains("readOnlyRootFilesystem=true"); }
}

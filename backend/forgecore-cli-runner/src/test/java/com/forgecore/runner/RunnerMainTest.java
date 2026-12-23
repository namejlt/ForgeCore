package com.forgecore.runner;
import static org.assertj.core.api.Assertions.assertThat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
class RunnerMainTest {
  @Test void mapsNetworkAccessMetadataToCliEnvironment() {
    var task = new RunnerTask(UUID.randomUUID(), UUID.randomUUID(), "codex", "prompt", null, ".", "m", null, "workspace-write", null, null, List.of(), Map.of("networkAccess", "true", "timeoutSeconds", "90"));
    Map<String,String> env = new LinkedHashMap<>();
    RunnerMain.applyMetadata(env, task);
    assertThat(env).containsEntry("FORGECORE_CLI_NETWORK_ACCESS", "true");
  }
  @Test void leavesNetworkAccessDisabledByDefault() {
    var task = new RunnerTask(UUID.randomUUID(), UUID.randomUUID(), "codex", "prompt", null, ".", null, null, "workspace-write", null, null, List.of(), Map.of());
    Map<String,String> env = new LinkedHashMap<>();
    RunnerMain.applyMetadata(env, task);
    assertThat(env).doesNotContainKey("FORGECORE_CLI_NETWORK_ACCESS");
  }
}

package com.forgecore.runner;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ProcessEnvironmentTest {
  @Test void clearsControlPlaneSecretsWhileKeepingOperatingSystemWhitelist() {
    ProcessBuilder builder = new ProcessBuilder("ignored");
    ProcessEnvironment.sanitize(builder, Map.of(
        "PATH", "/usr/bin",
        "SystemRoot", "C:\\Windows",
        "FORGECORE_DB_PASSWORD", "database-secret",
        "FORGECORE_DEEPSEEK_API_KEY", "model-secret",
        "GITLAB_TOKEN", "git-secret"), Map.of("CI", "1", "PATH", "/isolated/bin"));

    assertThat(builder.environment()).containsEntry("CI", "1");
    assertThat(builder.environment()).containsEntry("PATH", "/isolated/bin");
    assertThat(builder.environment()).containsEntry("SystemRoot", "C:\\Windows");
    assertThat(builder.environment()).doesNotContainKeys(
        "FORGECORE_DB_PASSWORD", "FORGECORE_DEEPSEEK_API_KEY", "GITLAB_TOKEN");
  }
}

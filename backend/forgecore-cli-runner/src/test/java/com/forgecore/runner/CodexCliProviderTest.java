package com.forgecore.runner;
import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
class CodexCliProviderTest {
  @TempDir Path temp;
  @Test void buildsIsolatedCodexCommandWithoutLeakingSecretInArguments() {
    var provider = new CodexCliProvider(new ObjectMapper());
    var invocation = new CliInvocation(UUID.randomUUID(), "fix the bug", "You review code", temp, temp.resolve("codex-home"), null, "gpt-5-codex", "high", "workspace-write", "session-1", "super-secret", Map.of("EXTRA", "1"), List.of(new McpServerConfig("forgecore gate", "http://gateway/mcp", null)));
    var command = provider.prepare(invocation);
    assertThat(command.argv()).containsSequence("codex", "exec", "--json", "--sandbox", "workspace-write");
    assertThat(command.argv()).contains("--model", "gpt-5-codex", "resume", "session-1", "-");
    assertThat(command.argv()).doesNotContain("fix the bug");
    assertThat(command.stdin()).isEqualTo("fix the bug");
    assertThat(command.argv()).noneMatch(a -> a.contains("super-secret"));
    assertThat(command.environment()).containsEntry("CODEX_API_KEY", "super-secret").containsEntry("GIT_TERMINAL_PROMPT", "0");
    assertThat(command.environment().get("CODEX_HOME")).endsWith("codex-home");

    var freshInvocation = new CliInvocation(UUID.randomUUID(), "fix the bug", "You review code", temp, temp.resolve("codex-home"), null, "gpt-5-codex", "high", "workspace-write", null, null, Map.of("FORGECORE_CLI_NETWORK_ACCESS", "true"), List.of());
    var fresh = provider.prepare(freshInvocation);
    assertThat(fresh.stdin()).contains("<system_instructions>", "You review code", "fix the bug");
    assertThat(fresh.argv()).contains("-c", "sandbox_workspace_write.network_access=true");
  }
  @Test void detectsAnExecutableVersion() {
    String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    var detection = new CodexCliProvider(new ObjectMapper()).detect(java);
    assertThat(detection.available()).isTrue();
  }
}

package com.forgecore.runner;
import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
class DeepSeekHarnessCliProviderTest {
 @TempDir Path temp;
 @Test void buildsIsolatedDeepSeekHarnessCommandWithoutLeakingSecret() throws Exception {
 var provider = new DeepSeekHarnessCliProvider(new ObjectMapper());
 Path workspace = temp.resolve("workspace");
 Path home = temp.resolve("dsh-home");
 var invocation = new CliInvocation(UUID.randomUUID(), "fix the bug", "Follow repository rules", workspace, home, null, "deepseek-v4.1-flash", "high", "workspace-write", null, "super-secret", Map.of("FORGECORE_DEEPSEEK_BASE_URL", "http://127.0.0.1:15721/v1"), List.of(new McpServerConfig("forgecore gate", "http://gateway/mcp", null)));
 PreparedCommand command = provider.prepare(invocation);
 assertThat(command.argv()).contains("--profile", "headless", "--json", "--permission-mode", "workspace-write", "--approval-policy", "never", "-");
 assertThat(command.argv()).contains("--patch", home.resolve(".dsh/forgecore-model.json").toString());
 for (String argument : command.argv()) assertThat(argument).doesNotContain("super-secret");
 assertThat(command.environment()).containsEntry("GIT_TERMINAL_PROMPT", "0").containsEntry("AGENTFLOW_CLI_API_KEY", "super-secret").containsEntry("DSH_HOME", home.resolve(".dsh").toString());
 assertThat(command.stdin()).contains("system_instructions").contains("Follow repository rules").contains("fix the bug");
 String modelPatch = Files.readString(home.resolve(".dsh/forgecore-model.json"));
 assertThat(modelPatch).contains("llm-pi-ai").contains("http://127.0.0.1:15721/v1").contains("deepseek-v4.1-flash").contains("agentflow-reasoning").contains("reasoningEffort").doesNotContain("super-secret");
 String mcpPatch = Files.readString(home.resolve(".dsh/forgecore-mcp.json"));
 assertThat(mcpPatch).contains("@deepseek-ai/dsh-mcp-client").contains("http://gateway/mcp");
 }
 @Test void sendsOnlyNewPromptWhenResumingAndUsesOfficialRoute() {
 var provider = new DeepSeekHarnessCliProvider(new ObjectMapper());
 Path workspace = temp.resolve("workspace");
 var invocation = new CliInvocation(UUID.randomUUID(), "continue", "ignored on resume", workspace, temp.resolve("home"), "dsh", "deepseek-v4.1-flash", "none", "read-only", "session-1", "secret", Map.of(), List.of());
 PreparedCommand command = provider.prepare(invocation);
 assertThat(command.argv()).contains("--permission-mode", "read-only", "--session-id", "session-1", "-");
 assertThat(command.argv()).contains("--patch");
 assertThat(command.stdin()).isEqualTo("continue");
 assertThat(command.environment()).containsEntry("DEEPSEEK_API_KEY", "secret").doesNotContainKey("AGENTFLOW_CLI_API_KEY");
 }
 @Test void detectsAnExecutableVersion() {
 String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
 var detection = new DeepSeekHarnessCliProvider(new ObjectMapper()).detect(java);
 assertThat(detection.available()).isTrue();
 }
}

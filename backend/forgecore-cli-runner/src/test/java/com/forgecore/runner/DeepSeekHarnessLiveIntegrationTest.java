package com.forgecore.runner;
import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
@EnabledIfEnvironmentVariable(named="FORGECORE_DSH_LIVE_TEST", matches="true")
class DeepSeekHarnessLiveIntegrationTest {
 @Test void runsRealHeadlessTaskThroughConfiguredGateway() throws Exception {
 String baseUrl = System.getenv("FORGECORE_DEEPSEEK_BASE_URL");
 String apiKey = System.getenv("FORGECORE_DEEPSEEK_API_KEY");
 assertThat(baseUrl).isNotBlank();
 assertThat(apiKey).isNotBlank();
 Path workspace = Files.createTempDirectory("forgecore-dsh-live-");
 Path home = workspace.resolveSibling(workspace.getFileName() + "-home");
 var provider = new DeepSeekHarnessCliProvider(new ObjectMapper());
 var invocation = new CliInvocation(UUID.randomUUID(), "Reply with exactly OK.", "You are a test agent.", workspace, home, System.getenv().getOrDefault("FORGECORE_DEEPSEEK_BINARY", "dsh"), "deepseek-v4.1-flash", "high", "read-only", null, apiKey, Map.of("FORGECORE_DEEPSEEK_BASE_URL", baseUrl), List.of());
 PreparedCommand command = provider.prepare(invocation);
 List<CliEvent> events = new ArrayList<>();
 ProcessResult process = new CliProcessRunner().run(command, null, Duration.ofSeconds(120), provider, events::add);
 RunnerResult result = CliResultCollector.collect(process, events, null, provider.kind());
 assertThat(result.exitCode()).isZero();
 assertThat(result.summary()).contains("OK");
 assertThat(result.stderr()).isBlank();
 assertThat(result.usage()).containsKey("input_tokens").containsKey("output_tokens");
 }
}

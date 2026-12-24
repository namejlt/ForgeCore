package com.forgecore.runner;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
public final class RunnerMain {
 private RunnerMain() {}
 public static void main(String[] args) throws Exception {
 ObjectMapper json = new ObjectMapper();
 String raw = args.length > 0 ? Files.readString(Path.of(args[0])) : System.getenv("FORGECORE_RUNNER_TASK");
 if (raw == null || raw.isBlank()) raw = new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
 RunnerTask task = json.readValue(raw, RunnerTask.class);
 String providerKind = normalizeProvider(task.provider());
 if (!Set.of("codex", "deepseek-harness").contains(providerKind)) throw new IllegalArgumentException("Unsupported Agent CLI provider: " + task.provider());
 String overrideWorkspace = firstNonBlank(System.getenv("FORGECORE_RUNNER_WORKSPACE"), task.workspacePath());
 Path workspace = Path.of(overrideWorkspace).toAbsolutePath().normalize();
 Files.createDirectories(workspace);
 boolean deepSeek = "deepseek-harness".equals(providerKind);
 String homeRoot = System.getenv("FORGECORE_RUNNER_HOME_ROOT");
 Path privateHome;
 if (homeRoot != null && !homeRoot.isBlank()) {
   privateHome = Path.of(homeRoot).resolve(task.attemptId().toString()).normalize();
 } else {
   String defaultHome = deepSeek ? workspace.resolveSibling(workspace.getFileName() + "-dsh-home").toString() : "/tmp/forgecore-codex-home";
   privateHome = Path.of(System.getenv().getOrDefault(deepSeek ? "FORGECORE_DSH_HOME" : "FORGECORE_CODEX_HOME", defaultHome)).resolve(task.attemptId().toString()).normalize();
 }
 Files.createDirectories(privateHome);
 AgentCliProvider provider = deepSeek ? new DeepSeekHarnessCliProvider(json) : new CodexCliProvider(json);
 String binary = System.getenv().getOrDefault(deepSeek ? "FORGECORE_DEEPSEEK_BINARY" : "FORGECORE_CODEX_BINARY", deepSeek ? "dsh" : "codex");
 Map<String,String> env = new LinkedHashMap<>(); env.put("HOME", privateHome.toString()); env.put("USERPROFILE", privateHome.toString());
 String apiKey;
 if (deepSeek) {
 String baseUrl = System.getenv("FORGECORE_DEEPSEEK_BASE_URL");
 if (baseUrl != null && !baseUrl.isBlank()) env.put("FORGECORE_DEEPSEEK_BASE_URL", baseUrl);
 apiKey = firstNonBlank(System.getenv("FORGECORE_DEEPSEEK_API_KEY"), System.getenv("DEEPSEEK_API_KEY"), System.getenv("AGENTFLOW_CLI_API_KEY"));
 } else {
 String baseUrl = System.getenv("FORGECORE_CODEX_BASE_URL");
 if (baseUrl != null && !baseUrl.isBlank()) env.put("OPENAI_BASE_URL", baseUrl);
 String catalog = System.getenv("FORGECORE_CODEX_MODEL_CATALOG");
 if (catalog != null && !catalog.isBlank()) env.put("FORGECORE_CODEX_MODEL_CATALOG", catalog);
 apiKey = System.getenv("CODEX_API_KEY");
 }
 applyMetadata(env, task);
 CliInvocation invocation = new CliInvocation(task.attemptId(), task.prompt(), task.systemPrompt(), workspace, privateHome, binary, task.model(), task.effort(), task.codexSandboxMode() == null ? "workspace-write" : task.codexSandboxMode(), task.resumeSessionId(), apiKey, env, task.mcpServers());
 PreparedCommand command = provider.prepare(invocation);
 List<CliEvent> events = new ArrayList<>();
 int timeoutSeconds = Optional.ofNullable(task.metadata()).map(current -> current.get("timeoutSeconds")).map(String::valueOf).map(RunnerMain::intOr).orElse(1800);
 ProcessResult process = new CliProcessRunner().run(command, null, Duration.ofSeconds(timeoutSeconds), provider, events::add);
 RunnerResult result = CliResultCollector.collect(process, events, task.resumeSessionId(), providerKind);
 System.out.println(json.writeValueAsString(result));
 System.out.flush();
 if (result.exitCode() != 0 || result.timedOut()) System.exit(result.exitCode() == 0 ? 124 : result.exitCode());
 }
 static void applyMetadata(Map<String,String> env, RunnerTask task) {
  if (task == null || task.metadata() == null) return;
  if ("true".equalsIgnoreCase(String.valueOf(task.metadata().getOrDefault("networkAccess", "false")))) env.put("FORGECORE_CLI_NETWORK_ACCESS", "true");
 }
 private static String normalizeProvider(String value) {
 if (value == null || value.isBlank()) return "codex";
 String provider = value.trim().toLowerCase(Locale.ROOT);
 if ("dsh".equals(provider) || "deepseek_harness".equals(provider) || "deepseek".equals(provider)) return "deepseek-harness";
 return provider;
 }
 private static int intOr(String value) { try { return Integer.parseInt(value); } catch (Exception ex) { return 1800; } }
 private static String firstNonBlank(String... values) {
 for (String value : values) if (value != null && !value.isBlank()) return value;
 return null;
 }
}

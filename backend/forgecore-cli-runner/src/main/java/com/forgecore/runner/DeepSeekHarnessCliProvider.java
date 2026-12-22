package com.forgecore.runner;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
public final class DeepSeekHarnessCliProvider implements AgentCliProvider {
 public static final String KIND = "deepseek-harness";
 private final ObjectMapper json;
 private final DeepSeekHarnessJsonlParser parser;
 public DeepSeekHarnessCliProvider(ObjectMapper json) { this.json = json; this.parser = new DeepSeekHarnessJsonlParser(json); }
 @Override public String kind() { return KIND; }
 @Override public CliDetection detect(String binary) {
 String executable = blank(binary) ? "dsh" : binary.trim();
 try {
 Map<String,String> env = new LinkedHashMap<>();
 List<String> argv = executable(executable, env);
 argv.add("--version");
 List<String> lines = new ArrayList<>();
 PreparedCommand command = new PreparedCommand(argv, env, Path.of("."), null, null);
 ProcessResult result = new CliProcessRunner().run(command, null, Duration.ofSeconds(10), line -> new CliEvent(CliEventType.UNKNOWN, line, Map.of()), event -> { if (!blank(event.message())) lines.add(event.message()); });
 String output = !blank(result.stderr()) ? firstLine(result.stderr()) : (lines.isEmpty() ? "detected" : lines.getFirst());
 return new CliDetection(result.exitCode() == 0, executable, output.trim(), result.exitCode() == 0 ? "DeepSeek Harness CLI available" : "DeepSeek Harness CLI exited with " + result.exitCode());
 } catch (Exception ex) {
 return new CliDetection(false, executable, "", ex.getMessage());
 }
 }
 @Override public PreparedCommand prepare(CliInvocation invocation) {
 Path workspace = invocation.workspace() == null ? Path.of(".").toAbsolutePath().normalize() : invocation.workspace().toAbsolutePath().normalize();
 Path home = invocation.privateHome() == null ? workspace.resolveSibling(workspace.getFileName() + "-dsh-home").toAbsolutePath().normalize() : invocation.privateHome().toAbsolutePath().normalize();
 Path dshHome = home.resolve(".dsh");
 try { Files.createDirectories(dshHome); } catch (IOException ex) { throw new IllegalStateException("Cannot create DeepSeek Harness private home", ex); }
 Map<String,String> env = new LinkedHashMap<>(invocation.environment());
 String baseUrl = firstNonBlank(env.get("FORGECORE_DEEPSEEK_BASE_URL"), env.get("DEEPSEEK_BASE_URL"));
 String model = blank(invocation.model()) ? "" : invocation.model().trim();
 String effort = normalizeEffort(invocation.effort());
 Path modelPatch = dshHome.resolve("forgecore-model.json");
 writeJson(modelPatch, modelPatch(baseUrl, model, effort));
 List<String> argv = executable(invocation.binary(), env);
 argv.add("--profile"); argv.add("headless");
 argv.add("--patch"); argv.add(modelPatch.toString());
 if (!invocation.mcpServers().isEmpty()) {
 Path mcpPatch = dshHome.resolve("forgecore-mcp.json");
 writeJson(mcpPatch, mcpPatch(invocation.mcpServers()));
 argv.add("--patch"); argv.add(mcpPatch.toString());
 }
 argv.add("--json");
 argv.add("--permission-mode"); argv.add(permission(invocation.sandboxMode()));
 argv.add("--approval-policy"); argv.add("never");
 if (!blank(invocation.resumeSessionId())) { argv.add("--session-id"); argv.add(invocation.resumeSessionId()); }
 argv.add("-");
 env.put("DSH_HOME", dshHome.toString());
 env.put("GIT_TERMINAL_PROMPT", "0");
 env.put("NO_COLOR", "1");
 if (!blank(invocation.apiKey())) {
 if (!blank(baseUrl)) env.put("AGENTFLOW_CLI_API_KEY", invocation.apiKey());
 else env.put("DEEPSEEK_API_KEY", invocation.apiKey());
 }
 return new PreparedCommand(argv, env, workspace, home, taskPrompt(invocation));
 }
 @Override public List<CliEvent> parse(String line) { return List.of(parser.parse(line)); }
 private List<Map<String,Object>> modelPatch(String baseUrl, String model, String effort) {
 List<Map<String,Object>> patch = new ArrayList<>();
 Map<String,Object> selection = new LinkedHashMap<>();
 if (!blank(baseUrl)) {
 if (blank(model)) throw new IllegalArgumentException("DeepSeek Harness custom base URL requires a model");
 String provider = blank(effort) ? "agentflow" : "agentflow-reasoning";
 Map<String,Object> modelConfig = new LinkedHashMap<>();
 modelConfig.put("id", model);
 modelConfig.put("compat", Map.of("thinkingFormat", "deepseek"));
 if (!blank(effort)) {
 Map<String,Object> efforts = new LinkedHashMap<>();
 efforts.put("off", null);
 efforts.put("low", "low");
 efforts.put("medium", "medium");
 efforts.put("high", "high");
 efforts.put("max", "max");
 modelConfig.put("reasoningEfforts", efforts);
 }
 Map<String,Object> providerConfig = new LinkedHashMap<>();
 providerConfig.put("displayName", "ForgeCore");
 providerConfig.put("apiKeyEnv", "AGENTFLOW_CLI_API_KEY");
 providerConfig.put("api", "openai-completions");
 providerConfig.put("baseURL", baseUrl.trim());
 providerConfig.put("models", List.of(modelConfig));
 Map<String,Object> pluginConfig = new LinkedHashMap<>();
 pluginConfig.put("providers", Map.of(provider, providerConfig));
 patch.add(Map.of("id", "llm-pi-ai", "config", pluginConfig));
 selection.put("provider", provider);
 selection.put("model", model);
 if (!blank(effort)) selection.put("reasoningEffort", effort);
 } else {
 if (!blank(model)) { selection.put("provider", "deepseek-official"); selection.put("model", model); }
 if (!blank(effort)) selection.put("reasoningEffort", effort);
 }
 if (!selection.isEmpty()) patch.add(Map.of("id", "agent-default-model", "config", selection));
 return patch;
 }
 private List<Map<String,Object>> mcpPatch(List<McpServerConfig> servers) {
 List<Map<String,Object>> inserts = new ArrayList<>();
 for (McpServerConfig server : servers) {
 if (server == null || blank(server.id())) continue;
 String name = server.id().replaceAll("[^A-Za-z0-9_-]", "_");
 if (name.length() > 32) name = name.substring(0, 32);
 Map<String,Object> config = new LinkedHashMap<>();
 config.put("serverName", name);
 config.put("toolCallTimeoutMs", 600000);
 if (!blank(server.url())) { config.put("transport", "streamable-http"); config.put("url", server.url()); }
 else if (!blank(server.command())) { config.put("transport", "stdio"); config.put("command", server.command()); }
 else continue;
 Map<String,Object> insert = new LinkedHashMap<>();
 insert.put("id", "forgecore-mcp-" + name);
 insert.put("name", "@deepseek-ai/dsh-mcp-client");
 insert.put("config", config);
 inserts.add(insert);
 }
 return List.of(Map.of("insert", inserts));
 }
 private List<String> executable(String binary, Map<String,String> env) {
 String requested = blank(binary) ? "dsh" : binary.trim();
 List<String> argv = new ArrayList<>();
 if (!isWindows()) { argv.add(requested); return argv; }
 String lower = requested.toLowerCase(Locale.ROOT);
 boolean batch = lower.endsWith(".cmd") || lower.endsWith(".bat");
 boolean bare = !requested.contains("/") && !requested.contains("\\") && !lower.contains(".");
 String commandName = requested;
 if (batch && (requested.contains("/") || requested.contains("\\"))) {
 Path resolved = Path.of(requested).toAbsolutePath().normalize();
 Path parent = resolved.getParent();
 if (parent != null) {
 String existing = env.getOrDefault("PATH", System.getenv().getOrDefault("PATH", ""));
 env.put("PATH", parent + File.pathSeparator + existing);
 }
 commandName = resolved.getFileName().toString();
 }
 if (batch || bare) {
 argv.add(System.getenv().getOrDefault("ComSpec", "cmd.exe"));
 argv.add("/d"); argv.add("/s"); argv.add("/c");
 }
 argv.add(commandName);
 return argv;
 }
 private String permission(String value) {
 if (blank(value)) return "workspace-write";
 String normalized = value.trim().toLowerCase(Locale.ROOT).replace("_", "-");
 if ("readonly".equals(normalized) || "read-only".equals(normalized)) return "read-only";
 if ("workspace-write".equals(normalized) || "write".equals(normalized)) return "workspace-write";
 throw new IllegalArgumentException("Unsafe DeepSeek Harness permission mode: " + value);
 }
 private String taskPrompt(CliInvocation invocation) {
 String prompt = invocation.prompt() == null ? "" : invocation.prompt();
 if (!blank(invocation.resumeSessionId())) return prompt;
 String system = invocation.systemPrompt() == null ? "" : invocation.systemPrompt().trim();
 if (system.isBlank()) return prompt;
 return "<system_instructions>\n" + system + "\n</system_instructions>\n\n" + prompt;
 }
 private void writeJson(Path path, Object value) {
 try { Files.writeString(path, json.writerWithDefaultPrettyPrinter().writeValueAsString(value), StandardCharsets.UTF_8); }
 catch (IOException ex) { throw new IllegalStateException("Cannot write DeepSeek Harness configuration", ex); }
 }
 private static String normalizeEffort(String value) {
 if (blank(value)) return "";
 String effort = value.trim().toLowerCase(Locale.ROOT);
 return "off".equals(effort) || "none".equals(effort) ? "" : effort;
 }
 private static String firstLine(String value) {
 if (value == null) return "detected";
 for (String line : value.split("\\R")) if (!line.isBlank()) return line.trim();
 return "detected";
 }
 private static String firstNonBlank(String first, String second) { return !blank(first) ? first.trim() : (blank(second) ? "" : second.trim()); }
 private static boolean blank(String value) { return value == null || value.isBlank(); }
 private static boolean isWindows() { return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win"); }
}

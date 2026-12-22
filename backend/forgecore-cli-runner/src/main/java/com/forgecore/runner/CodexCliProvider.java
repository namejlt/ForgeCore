package com.forgecore.runner;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
public final class CodexCliProvider implements AgentCliProvider {
  private final CodexJsonlParser parser;
  public CodexCliProvider(ObjectMapper mapper) { this.parser = new CodexJsonlParser(mapper); }
  @Override public String kind() { return "codex"; }
  @Override public CliDetection detect(String binary) {
    String executable = blank(binary) ? "codex" : binary;
    try {
      ProcessResult result = new CliProcessRunner().run(new PreparedCommand(List.of(executable, "--version"), Map.of(), Path.of("."), null), null, Duration.ofSeconds(5), line -> new CliEvent(CliEventType.UNKNOWN, line, Map.of()), event -> {});
      String output = result.stderr().isBlank() ? "detected" : result.stderr().lines().findFirst().orElse("detected");
      return new CliDetection(result.exitCode() == 0, executable, output.trim(), result.exitCode() == 0 ? "Codex CLI available" : "Codex CLI exited with " + result.exitCode());
    } catch (Exception ex) { return new CliDetection(false, executable, "", ex.getMessage()); }
  }
  @Override public PreparedCommand prepare(CliInvocation invocation) {
    try { if (invocation.privateHome() != null) Files.createDirectories(invocation.privateHome()); } catch (IOException ex) { throw new IllegalStateException("Cannot create Codex private home", ex); }
    String binary = blank(invocation.binary()) ? "codex" : invocation.binary();
    String sandbox = blank(invocation.sandboxMode()) ? "workspace-write" : invocation.sandboxMode();
    List<String> argv = new ArrayList<>(List.of(binary, "exec", "--json", "--sandbox", sandbox, "-c", "approval_policy=never"));
    if ("true".equalsIgnoreCase(invocation.environment().get("FORGECORE_CLI_NETWORK_ACCESS"))) {
      argv.add("-c"); argv.add("sandbox_workspace_write.network_access=true");
    }
    if (!blank(invocation.model())) { argv.add("--model"); argv.add(invocation.model()); }
    if (!blank(invocation.effort())) { argv.add("-c"); argv.add("model_reasoning_effort=" + invocation.effort()); }
    String baseUrl = invocation.environment().get("OPENAI_BASE_URL"); if (!blank(baseUrl)) { argv.add("-c"); argv.add("openai_base_url=" + baseUrl); }
    String catalog = invocation.environment().get("FORGECORE_CODEX_MODEL_CATALOG"); if (!blank(catalog)) { argv.add("-c"); argv.add("model_catalog_json=" + quote(catalog)); }
    for (McpServerConfig server : invocation.mcpServers()) {
      if (!blank(server.url())) { argv.add("-c"); argv.add("mcp_servers." + safeId(server.id()) + ".url=" + quote(server.url())); }
    }
    if (!blank(invocation.resumeSessionId())) { argv.add("resume"); argv.add(invocation.resumeSessionId()); }
    argv.add("-");
    Map<String,String> env = new LinkedHashMap<>(invocation.environment());
    env.put("GIT_TERMINAL_PROMPT", "0");
    if (invocation.privateHome() != null) env.put("CODEX_HOME", invocation.privateHome().toAbsolutePath().toString());
    if (!blank(invocation.apiKey())) { env.put("CODEX_API_KEY", invocation.apiKey()); env.put("OPENAI_API_KEY", invocation.apiKey()); }
    return new PreparedCommand(argv, env, invocation.workspace(), invocation.privateHome(), taskPrompt(invocation));
  }
  @Override public List<CliEvent> parse(String line) { return List.of(parser.parse(line)); }
  private static boolean blank(String s) { return s == null || s.isBlank(); }
  private static String taskPrompt(CliInvocation invocation) {
    String prompt = invocation.prompt() == null ? "" : invocation.prompt();
    if (!blank(invocation.resumeSessionId())) return prompt;
    String system = invocation.systemPrompt() == null ? "" : invocation.systemPrompt().trim();
    if (system.isBlank()) return prompt;
    return "<system_instructions>\n" + system + "\n</system_instructions>\n\n" + prompt;
  }
  private static String quote(String value) { return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""; }
  private static String safeId(String value) { String id = value == null ? "mcp" : value.replaceAll("[^A-Za-z0-9_-]", "_"); return id.isBlank() ? "mcp" : id; }
}

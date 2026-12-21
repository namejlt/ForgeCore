package com.forgecore.runner;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
public final class RunnerMain {
  private RunnerMain() {}
  public static void main(String[] args) throws Exception {
    ObjectMapper json = new ObjectMapper(); String raw = args.length > 0 ? Files.readString(Path.of(args[0])) : System.getenv("FORGECORE_RUNNER_TASK"); if (raw == null || raw.isBlank()) raw = new String(System.in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); RunnerTask task = json.readValue(raw, RunnerTask.class);
    if (!"codex".equals(task.provider())) throw new IllegalArgumentException("Only codex is certified");
    List<CliEvent> events = new ArrayList<>(); CodexCliProvider provider = new CodexCliProvider(json); Path workspace = Path.of(task.workspacePath()); Path privateHome = Path.of(System.getenv().getOrDefault("FORGECORE_CODEX_HOME", "/tmp/forgecore-codex-home")).resolve(task.attemptId().toString()).normalize();
    CliInvocation invocation = new CliInvocation(task.attemptId(), task.prompt(), task.systemPrompt(), workspace, privateHome, System.getenv().getOrDefault("FORGECORE_CODEX_BINARY", "codex"), task.model(), task.effort(), task.codexSandboxMode() == null ? "workspace-write" : task.codexSandboxMode(), task.resumeSessionId(), System.getenv("CODEX_API_KEY"), Map.of(), task.mcpServers()); PreparedCommand command = provider.prepare(invocation);
    int timeoutSeconds = Optional.ofNullable(task.metadata()).map(m -> m.get("timeoutSeconds")).map(String::valueOf).map(RunnerMain::intOr).orElse(1800); ProcessResult process = new CliProcessRunner().run(command, null, Duration.ofSeconds(timeoutSeconds), provider, events::add);
    String session = events.stream().filter(e -> e.type() == CliEventType.SESSION).map(CliEvent::message).filter(Objects::nonNull).findFirst().orElse(task.resumeSessionId()); String summary = events.stream().filter(e -> e.type() == CliEventType.MESSAGE).map(CliEvent::message).filter(Objects::nonNull).reduce((a,b) -> b).orElse(""); Map<String,Object> usage = events.stream().filter(e -> e.type() == CliEventType.COMPLETED).map(CliEvent::data).findFirst().orElse(Map.of());
    RunnerResult result = new RunnerResult(process.exitCode(), process.timedOut(), session, summary, List.of(), usage, process.stderr()); System.out.println(json.writeValueAsString(result)); System.out.flush(); if (process.exitCode() != 0 || process.timedOut()) System.exit(process.exitCode() == 0 ? 124 : process.exitCode());
  }
  private static int intOr(String value) { try { return Integer.parseInt(value); } catch (Exception ex) { return 1800; } }
}

package com.forgecore.app.executor;
import com.forgecore.app.secret.SecretResolver;
import com.forgecore.runner.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
@Component @ConditionalOnProperty(name="forgecore.executor.mode", havingValue="local", matchIfMissing=true)
public class LocalProcessRunnerLauncher implements RunnerLauncher {
  private final ObjectMapper json; private final SecretResolver secrets; private final String binary;
  public LocalProcessRunnerLauncher(ObjectMapper json, SecretResolver secrets, @Value("${forgecore.executor.codex-binary:codex}") String binary) { this.json = json; this.secrets = secrets; this.binary = binary; }
  private static Map<String,Object> copyMap(Map<?,?> source) { Map<String,Object> result = new LinkedHashMap<>(); source.forEach((k,v) -> result.put(String.valueOf(k), v)); return result; }
  @Override public RunnerResult launch(RunnerTask task, Duration timeout) { if (!"codex".equals(task.provider())) throw new IllegalArgumentException("Only codex is certified"); try { Path workspace = Path.of(task.workspacePath()).toAbsolutePath().normalize(); Files.createDirectories(workspace); Path home = workspace.resolveSibling(workspace.getFileName() + "-codex-home").normalize(); String apiKey = task.credentialSecretRef() == null || task.credentialSecretRef().isBlank() ? null : secrets.resolve(task.credentialSecretRef()); var provider = new CodexCliProvider(json); var invocation = new CliInvocation(task.attemptId(), task.prompt(), task.systemPrompt(), workspace, home, binary, task.model(), task.effort(), task.codexSandboxMode(), task.resumeSessionId(), apiKey, Map.of(), task.mcpServers()); PreparedCommand command = provider.prepare(invocation); List<CliEvent> events = new ArrayList<>(); ProcessResult process = new CliProcessRunner().run(command, null, timeout, provider, events::add); String session = events.stream().filter(e -> e.type() == CliEventType.SESSION).map(CliEvent::message).filter(Objects::nonNull).findFirst().orElse(task.resumeSessionId()); String summary = events.stream().filter(e -> e.type() == CliEventType.MESSAGE).map(CliEvent::message).filter(Objects::nonNull).reduce((a,b) -> b).orElse(""); Map<String,Object> eventData = events.stream().filter(e -> e.type() == CliEventType.COMPLETED).map(CliEvent::data).findFirst().orElse(Map.of()); Map<String,Object> usage = eventData.get("usage") instanceof Map<?,?> nested ? copyMap(nested) : eventData; return new RunnerResult(process.exitCode(), process.timedOut(), session, summary, List.of(), usage, process.stderr()); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException("Runner interrupted", ex); } catch (Exception ex) { throw new IllegalStateException("Local CLI runner failed: " + ex.getMessage(), ex); } }
}

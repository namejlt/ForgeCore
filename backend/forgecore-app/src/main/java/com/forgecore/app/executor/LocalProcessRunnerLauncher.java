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
 private final ObjectMapper json;
 private final SecretResolver secrets;
 private final String codexBinary;
 private final String deepSeekBinary;
 private final String codexBaseUrl;
 private final String codexModelCatalog;
 private final String deepSeekBaseUrl;
 public LocalProcessRunnerLauncher(ObjectMapper json, SecretResolver secrets,
 @Value("${forgecore.executor.codex-binary:codex}") String codexBinary,
 @Value("${forgecore.executor.deepseek-binary:dsh}") String deepSeekBinary,
 @Value("${forgecore.executor.codex-base-url:}") String codexBaseUrl,
 @Value("${forgecore.executor.codex-model-catalog:}") String codexModelCatalog,
 @Value("${forgecore.executor.deepseek-base-url:}") String deepSeekBaseUrl) {
 this.json = json; this.secrets = secrets; this.codexBinary = codexBinary; this.deepSeekBinary = deepSeekBinary;
 this.codexBaseUrl = codexBaseUrl; this.codexModelCatalog = codexModelCatalog; this.deepSeekBaseUrl = deepSeekBaseUrl;
 }
 @Override public RunnerResult launch(RunnerTask task, Duration timeout) {
 String providerKind = normalizeProvider(task.provider());
 if (!Set.of("codex", "deepseek-harness").contains(providerKind)) throw new IllegalArgumentException("Only codex and deepseek-harness are certified");
 try {
 Path workspace = Path.of(task.workspacePath()).toAbsolutePath().normalize();
 Files.createDirectories(workspace);
 String homeSuffix = "deepseek-harness".equals(providerKind) ? "-dsh-home" : "-codex-home";
 Path home = workspace.resolveSibling(workspace.getFileName() + homeSuffix).normalize();
 String apiKey = blank(task.credentialSecretRef()) ? null : secrets.resolve(task.credentialSecretRef());
 Map<String,String> environment = new LinkedHashMap<>();
 environment.put("GIT_TERMINAL_PROMPT", "0");
 AgentCliProvider provider;
 String binary;
 if ("deepseek-harness".equals(providerKind)) {
 if (!blank(deepSeekBaseUrl)) environment.put("FORGECORE_DEEPSEEK_BASE_URL", deepSeekBaseUrl);
 provider = new DeepSeekHarnessCliProvider(json);
 binary = deepSeekBinary;
 } else {
 if (!blank(codexBaseUrl)) environment.put("OPENAI_BASE_URL", codexBaseUrl);
 if (!blank(codexModelCatalog)) environment.put("FORGECORE_CODEX_MODEL_CATALOG", codexModelCatalog);
 provider = new CodexCliProvider(json);
 binary = codexBinary;
 }
 CliInvocation invocation = new CliInvocation(task.attemptId(), task.prompt(), task.systemPrompt(), workspace, home, binary, task.model(), task.effort(), task.codexSandboxMode(), task.resumeSessionId(), apiKey, environment, task.mcpServers());
 PreparedCommand command = provider.prepare(invocation);
 List<CliEvent> events = new ArrayList<>();
 ProcessResult process = new CliProcessRunner().run(command, null, timeout, provider, events::add);
 return CliResultCollector.collect(process, events, task.resumeSessionId(), providerKind);
 } catch (InterruptedException ex) {
 Thread.currentThread().interrupt();
 throw new IllegalStateException("Runner interrupted", ex);
 } catch (Exception ex) {
 throw new IllegalStateException("Local CLI runner failed: " + ex.getMessage(), ex);
 }
 }
 private static String normalizeProvider(String value) {
 if (blank(value)) return "codex";
 String provider = value.trim().toLowerCase(Locale.ROOT);
 if ("dsh".equals(provider) || "deepseek_harness".equals(provider) || "deepseek".equals(provider)) return "deepseek-harness";
 return provider;
 }
 private static boolean blank(String value) { return value == null || value.isBlank(); }
}

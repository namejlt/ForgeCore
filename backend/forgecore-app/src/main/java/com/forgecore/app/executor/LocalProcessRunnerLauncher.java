package com.forgecore.app.executor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.secret.SecretResolver;
import com.forgecore.runner.AgentCliProvider;
import com.forgecore.runner.CliEvent;
import com.forgecore.runner.CliInvocation;
import com.forgecore.runner.CliProcessRunner;
import com.forgecore.runner.CliResultCollector;
import com.forgecore.runner.CodexCliProvider;
import com.forgecore.runner.DeepSeekHarnessCliProvider;
import com.forgecore.runner.PreparedCommand;
import com.forgecore.runner.ProcessResult;
import com.forgecore.runner.RunnerResult;
import com.forgecore.runner.RunnerTask;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "forgecore.executor.mode", havingValue = "local", matchIfMissing = true)
public class LocalProcessRunnerLauncher implements RunnerLauncher {
  private final ObjectMapper json;
  private final SecretResolver secrets;
  private final SandboxSupport sandbox;
  private final String codexBinary;
  private final String deepSeekBinary;
  private final String codexBaseUrl;
  private final String codexModelCatalog;
  private final String deepSeekBaseUrl;

  public LocalProcessRunnerLauncher(
      ObjectMapper json,
      SecretResolver secrets,
      SandboxSupport sandbox,
      @Value("${forgecore.executor.codex-binary:codex}") String codexBinary,
      @Value("${forgecore.executor.deepseek-binary:dsh}") String deepSeekBinary,
      @Value("${forgecore.executor.codex-base-url:}") String codexBaseUrl,
      @Value("${forgecore.executor.codex-model-catalog:}") String codexModelCatalog,
      @Value("${forgecore.executor.deepseek-base-url:}") String deepSeekBaseUrl) {
    this.json = json;
    this.secrets = secrets;
    this.sandbox = sandbox;
    this.codexBinary = codexBinary;
    this.deepSeekBinary = deepSeekBinary;
    this.codexBaseUrl = codexBaseUrl;
    this.codexModelCatalog = codexModelCatalog;
    this.deepSeekBaseUrl = deepSeekBaseUrl;
  }

  @Override
  public RunnerResult launch(RunnerTask task, Duration timeout) {
    String providerKind = normalizeProvider(task.provider());
    if (!Set.of("codex", "deepseek-harness").contains(providerKind)) {
      throw new IllegalArgumentException("Only codex and deepseek-harness are certified");
    }
    try {
      Path workspace = Path.of(task.workspacePath()).toAbsolutePath().normalize();
      Files.createDirectories(workspace);
      String homeSuffix = "deepseek-harness".equals(providerKind) ? "-dsh-home" : "-codex-home";
      Path home = workspace.resolveSibling(workspace.getFileName() + homeSuffix).normalize();
      Files.createDirectories(home);
      String apiKey = blank(task.credentialSecretRef()) ? null : secrets.resolve(task.credentialSecretRef());
      Map<String, String> environment = new LinkedHashMap<>();
      environment.put("GIT_TERMINAL_PROMPT", "0");
      environment.put("HOME", home.toString());
      environment.put("USERPROFILE", home.toString());
      if (task.metadata() != null && !blank(task.metadata().get("networkAccess"))) {
        environment.put("FORGECORE_CLI_NETWORK_ACCESS", task.metadata().get("networkAccess"));
      }
      AgentCliProvider provider;
      String binary;
      if ("deepseek-harness".equals(providerKind)) {
        String baseUrl = firstNonBlank(deepSeekBaseUrl, System.getenv("FORGECORE_DEEPSEEK_BASE_URL"), System.getenv("DEEPSEEK_BASE_URL"));
        if (!blank(baseUrl)) environment.put("FORGECORE_DEEPSEEK_BASE_URL", baseUrl);
        if (blank(apiKey)) apiKey = firstNonBlank(System.getenv("FORGECORE_DEEPSEEK_API_KEY"), System.getenv("DEEPSEEK_API_KEY"), System.getenv("AGENTFLOW_CLI_API_KEY"));
        provider = new DeepSeekHarnessCliProvider(json);
        binary = deepSeekBinary;
      } else {
        String baseUrl = firstNonBlank(codexBaseUrl, System.getenv("OPENAI_BASE_URL"));
        if (!blank(baseUrl)) environment.put("OPENAI_BASE_URL", baseUrl);
        String catalog = firstNonBlank(codexModelCatalog, System.getenv("FORGECORE_CODEX_MODEL_CATALOG"));
        if (!blank(catalog)) environment.put("FORGECORE_CODEX_MODEL_CATALOG", catalog);
        if (blank(apiKey)) apiKey = firstNonBlank(System.getenv("CODEX_API_KEY"), System.getenv("OPENAI_API_KEY"));
        if (blank(apiKey)) copyHostCodexAuth(home);
        provider = new CodexCliProvider(json);
        binary = codexBinary;
      }
      CliInvocation invocation = new CliInvocation(task.attemptId(), task.prompt(), task.systemPrompt(), workspace, home, binary,
          task.model(), task.effort(), task.codexSandboxMode(), task.resumeSessionId(), apiKey, environment, task.mcpServers());
      PreparedCommand command = provider.prepare(invocation);
      if (sandbox.dockerEnabled()) {
        boolean networkAccess = task.metadata() != null && "true".equalsIgnoreCase(String.valueOf(task.metadata().getOrDefault("networkAccess", "false")));
        command = sandbox.wrapCli(command, workspace, home, "deepseek-harness".equals(providerKind) ? "dsh" : "codex", networkAccess);
      }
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

  private void copyHostCodexAuth(Path privateHome) {
    Path hostHome = Path.of(firstNonBlank(System.getenv("CODEX_HOME"), Path.of(System.getProperty("user.home"), ".codex").toString()));
    Path auth = hostHome.resolve("auth.json");
    if (!Files.exists(auth)) return;
    try {
      Files.copy(auth, privateHome.resolve("auth.json"), StandardCopyOption.REPLACE_EXISTING);
      Path config = hostHome.resolve("config.toml");
      if (Files.exists(config)) Files.copy(config, privateHome.resolve("config.toml"), StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException ignored) {
      // The CLI will report a clear authentication error if host login cannot be reused.
    }
  }

  private static String normalizeProvider(String value) {
    if (blank(value)) return "codex";
    String provider = value.trim().toLowerCase(Locale.ROOT);
    if ("dsh".equals(provider) || "deepseek_harness".equals(provider) || "deepseek".equals(provider)) return "deepseek-harness";
    return provider;
  }

  private static String firstNonBlank(String... values) {
    for (String value : values) if (!blank(value)) return value.trim();
    return null;
  }

  private static boolean blank(String value) { return value == null || value.isBlank(); }
}

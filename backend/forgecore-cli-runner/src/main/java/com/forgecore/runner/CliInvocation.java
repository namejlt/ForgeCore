package com.forgecore.runner;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
public record CliInvocation(UUID attemptId, String prompt, String systemPrompt, Path workspace, Path privateHome,
    String binary, String model, String effort, String sandboxMode, String resumeSessionId,
    String apiKey, Map<String, String> environment, List<McpServerConfig> mcpServers) {
  public CliInvocation { environment = environment == null ? Map.of() : Map.copyOf(environment); mcpServers = mcpServers == null ? List.of() : List.copyOf(mcpServers); }
}

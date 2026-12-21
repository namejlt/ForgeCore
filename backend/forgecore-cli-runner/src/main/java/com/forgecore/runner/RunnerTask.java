package com.forgecore.runner;
import java.util.List;
import java.util.Map;
import java.util.UUID;
public record RunnerTask(UUID runId, UUID attemptId, String provider, String prompt, String systemPrompt,
    String workspacePath, String model, String effort, String codexSandboxMode, String resumeSessionId,
    String credentialSecretRef, List<McpServerConfig> mcpServers, Map<String, String> metadata) {}

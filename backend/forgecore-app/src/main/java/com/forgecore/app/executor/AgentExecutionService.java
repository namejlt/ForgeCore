package com.forgecore.app.executor;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.artifact.ArtifactService;
import com.forgecore.app.artifact.ArtifactView;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.app.quality.QualityService;
import com.forgecore.app.requirement.RequirementService;
import com.forgecore.app.workflow.temporal.SopActivities;
import com.forgecore.domain.artifact.ArtifactType;
import com.forgecore.domain.artifact.JsonSchemaValidator;
import com.forgecore.runner.RunnerResult;
import com.forgecore.runner.RunnerTask;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AgentExecutionService {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private static final Set<String> COMMAND_NODE_TYPES = Set.of("script","command","build","test","git");
  private static final Set<String> SUPPORTED_TOOLS = Set.of("git","file","shell","http","browser","database_readonly","mcp","ci","test","artifact");
  private final TenantDatabase db;
  private final ObjectMapper json;
  private final RunnerLauncher launcher;
  private final GitWorkspaceService workspaces;
  private final ArtifactService artifacts;
  private final QualityService quality;
  private final RequirementService requirements;

  public AgentExecutionService(
      TenantDatabase db,
      ObjectMapper json,
      RunnerLauncher launcher,
      GitWorkspaceService workspaces,
      ArtifactService artifacts,
      QualityService quality,
      RequirementService requirements) {
    this.db = db;
    this.json = json;
    this.launcher = launcher;
    this.workspaces = workspaces;
    this.artifacts = artifacts;
    this.quality = quality;
    this.requirements = requirements;
  }

  public SopActivities.NodeResult execute(UUID org, SopActivities.NodeTask task) {
    String nodeType = task.type() == null ? "" : task.type().trim().toLowerCase(Locale.ROOT);
    if (COMMAND_NODE_TYPES.contains(nodeType)) return executeCommandNode(org, task, nodeType);
    if ("quality_gate".equals(nodeType)) return executeQualityGate(org, task);
    if (!"agent".equals(nodeType)) {
      String label = switch (nodeType) { case "start" -> "流程已开始"; case "end" -> "流程已完成"; default -> "确定性节点已完成"; };
      Map<String,Object> output = new LinkedHashMap<>();
      output.put("status", "succeeded");
      output.put("summary", label);
      output.put("message", label);
      return persistSyntheticNode(org, task, nodeType, "succeeded", output, null, null);
    }
    if (task.agentVersionId() == null) return failed(task.key(), "AGENT_VERSION_MISSING", "Agent node must bind an agent version");

    ExecutionContext ctx = loadContext(org, task);
    if (!"cli".equals(ctx.executorType())) return failContext(org, ctx, "UNSUPPORTED_EXECUTOR", "Only CLI executor is enabled");
    if (!Set.of("codex","deepseek-harness").contains(ctx.cliKind())) return failContext(org, ctx, "UNSUPPORTED_CLI", "Only Codex CLI and DeepSeek Harness are certified");

    Map<String,Object> input = readMap(ctx.runInput());
    String model = ctx.modelCode() == null ? stringValue(ctx.config().get("model")) : ctx.modelCode();
    String effort = stringValue(ctx.config().get("effort"));
    String sandbox = stringValue(ctx.config().getOrDefault("sandboxMode", ctx.config().getOrDefault("codexSandboxMode", "workspace-write")));
    String resume = stringValue(ctx.config().get("resumeSessionId"));
    List<UUID> selectedRepositories = parseUuids(input.get("selectedRepositories"));
    if (!Set.of("read-only","workspace-write").contains(sandbox)) return failContext(org, ctx, "UNSAFE_SANDBOX", "Only read-only or workspace-write sandbox is allowed");
    for (String tool : ctx.toolAllowlist()) {
      if (!SUPPORTED_TOOLS.contains(tool)) return failContext(org, ctx, "UNAUTHORIZED_TOOL", "Tool is not allowed: " + tool);
      Integer configured = db.inTenant(org, jdbc -> jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_tool_definition WHERE organization_id = ? AND tool_code = ? AND status = 'active'", Integer.class, org, tool));
      if (configured == null || configured == 0) return failContext(org, ctx, "TOOL_NOT_CONFIGURED", "Tool definition is not active: " + tool);
    }

    db.inTenant(org, jdbc -> {
      jdbc.update("INSERT INTO forgecore.fc_execution_attempt(id, organization_id, node_execution_id, attempt_no, executor_type, executor_name, agent_version_id, model_code, status, output_summary, started_at) VALUES (?, ?, ?, ?, 'cli', ?, ?, ?, 'running', '{}'::jsonb, now())",
          ctx.attemptId(), org, ctx.nodeExecutionId(), ctx.attemptNo(), ctx.cliKind(), task.agentVersionId(), model);
      return null;
    });

    GitWorkspaceService.WorkspaceContext workspaceContext;
    try {
      workspaceContext = workspaces.prepare(org, ctx.projectId(), task.runId(), ctx.attemptId(), selectedRepositories);
    } catch (RuntimeException ex) {
      return finishFailure(org, task, ctx, ex.getMessage(), Map.of());
    }

    String prompt = buildAgentPrompt(ctx, input, workspaceContext);
    Map<String,String> runnerMetadata = new LinkedHashMap<>();
    long timeoutSeconds = longValue(task.config().get("timeoutSeconds"), 1800);
    runnerMetadata.put("timeoutSeconds", String.valueOf(timeoutSeconds));
    runnerMetadata.put("networkAccess", String.valueOf(task.config().getOrDefault("networkAccess", false)));
    RunnerTask runnerTask = new RunnerTask(task.runId(), ctx.attemptId(), ctx.cliKind(), prompt, ctx.systemPrompt(),
        workspaceContext.workspace().toString(), model, effort, sandbox, resume, ctx.secretRef(), List.of(), runnerMetadata);
    RunnerResult result;
    try {
      result = launcher.launch(runnerTask, Duration.ofSeconds(timeoutSeconds));
    } catch (RuntimeException ex) {
      result = new RunnerResult(1, false, null, "", List.of(), Map.of(), ex.getMessage());
    }

    Map<String,Object> usage = result.usage() == null ? Map.of() : result.usage();
    long inputTokens = longValue(usage.get("input_tokens"), 0);
    long outputTokens = longValue(usage.get("output_tokens"), 0);
    long totalTokens = inputTokens + outputTokens;
    BigDecimal costAmount = decimal(firstNonNull(usage.get("cost_amount"), usage.get("cost_usd")));
    boolean outputValid = true;
    String outputValidationError = null;
    if (!result.timedOut() && ctx.tokenBudget() > 0 && totalTokens > ctx.tokenBudget()) {
      outputValid = false;
      outputValidationError = "Agent token budget exceeded: used " + totalTokens + " tokens, budget " + ctx.tokenBudget();
    }
    if (!result.timedOut() && ctx.costBudget().signum() > 0 && costAmount.compareTo(ctx.costBudget()) > 0) {
      outputValid = false;
      outputValidationError = "Agent cost budget exceeded: used " + costAmount + ", budget " + ctx.costBudget();
    }
    if (!result.timedOut() && !ctx.outputSchema().isEmpty()) {
      try {
        Object parsedOutput = json.readValue(result.summary() == null ? "" : result.summary(), Object.class);
        List<String> errors = JsonSchemaValidator.validate(ctx.outputSchema(), parsedOutput);
        if (!errors.isEmpty()) {
          outputValid = false;
          outputValidationError = "Agent output schema validation failed: " + errors;
        }
      } catch (Exception ex) {
        outputValid = false;
        outputValidationError = "Agent output is not valid JSON: " + ex.getMessage();
      }
    }

    boolean success = result.exitCode() == 0 && !result.timedOut() && outputValid;
    String failureMessage;
    if (result.timedOut()) {
      String detail = result.stderr() == null ? "" : result.stderr().trim();
      failureMessage = "Agent CLI timed out after " + timeoutSeconds + " seconds";
      if (!detail.isBlank()) failureMessage += "; last stderr: " + truncate(detail, 2000);
    } else {
      failureMessage = outputValidationError != null ? outputValidationError : result.stderr();
    }
    GitWorkspaceService.FinalizeResult finalized = null;
    if (success) {
      try {
        finalized = workspaces.finalizeRun(workspaceContext, task.runId());
      } catch (RuntimeException ex) {
        success = false;
        failureMessage = "Git finalization failed: " + ex.getMessage();
      }
    }
    List<UUID> artifactIds = new ArrayList<>();
    if (success && ctx.task().config().get("outputArtifactType") != null) {
      try {
        artifactIds.addAll(createConfiguredArtifacts(org, ctx, result));
      } catch (RuntimeException ex) {
        success = false;
        failureMessage = "Artifact generation failed: " + ex.getMessage();
      }
    }

    Map<String,Object> output = new LinkedHashMap<>();
    output.put("summary", result.summary() == null ? "" : result.summary());
    output.put("sessionId", result.sessionId());
    output.put("usage", result.usage());
    output.put("provider", ctx.cliKind());
    output.put("model", model);
    output.put("timedOut", result.timedOut());
    if (result.timedOut()) output.put("timeoutSeconds", timeoutSeconds);
    if (!artifactIds.isEmpty()) output.put("artifactIds", artifactIds.stream().map(UUID::toString).toList());
    if (finalized != null) {
      output.put("sourceBranch", finalized.sourceBranch());
      output.put("baseCommit", finalized.baseCommit());
      if (finalized.commitSha() != null) output.put("commitSha", finalized.commitSha());
      if (finalized.changedFiles() != null) output.put("changedFiles", finalized.changedFiles());
      output.put("pushed", finalized.pushed());
      output.put("gitMessage", finalized.message());
      output.put("workspacePath", workspaceContext.workspace().toString());
      output.put("repositories", finalized.repositories().stream().map(repo -> {
        Map<String,Object> item = new LinkedHashMap<>();
        item.put("repositoryId", repo.repositoryId().toString());
        item.put("path", repo.path());
        item.put("sourceBranch", repo.sourceBranch());
        item.put("baseCommit", repo.baseCommit());
        if (repo.commitSha() != null) item.put("commitSha", repo.commitSha());
        item.put("changedFiles", repo.changedFiles());
        item.put("pushed", repo.pushed());
        item.put("localUpdated", repo.localUpdated());
        return item;
      }).toList());
    }
    if (!success) output.put("message", failureMessage == null ? "Agent execution failed" : failureMessage);

    final boolean finalSuccess = success;
    final String finalFailure = failureMessage;
    final RunnerResult finalResult = result;
    final Map<String,Object> finalOutput = output;
    final String finalErrorCode = finalSuccess ? null : finalResult.timedOut() ? "CLI_TIMEOUT" : "CLI_EXECUTION_FAILED";
    return db.inTenant(org, jdbc -> {
      String status = finalSuccess ? "succeeded" : finalResult.timedOut() ? "timeout" : "failed";

      jdbc.update("UPDATE forgecore.fc_execution_attempt SET status = ?, output_summary = ?::jsonb, error_code = ?, error_message = ?, input_tokens = ?, output_tokens = ?, total_cost = ?, completed_at = now() WHERE id = ?",
          status, write(finalOutput), finalErrorCode, finalSuccess ? null : finalFailure, inputTokens, outputTokens, costAmount, ctx.attemptId());
      jdbc.update("UPDATE forgecore.fc_node_execution SET status = ?, output_snapshot = ?::jsonb, error_code = ?, error_message = ?, completed_at = now(), updated_at = now() WHERE id = ?",
          finalSuccess ? "succeeded" : "failed", write(finalOutput), finalErrorCode, finalSuccess ? null : finalFailure, ctx.nodeExecutionId());
      if (inputTokens > 0 || outputTokens > 0 || costAmount.signum() > 0) {
        String usageModel = ctx.modelCode() == null ? stringValue(ctx.config().get("model")) : ctx.modelCode();
        if (usageModel == null || usageModel.isBlank()) usageModel = "unknown";
        jdbc.update("INSERT INTO forgecore.fc_model_usage(id, organization_id, project_id, run_id, node_execution_id, attempt_id, provider_code, model_code, input_tokens, output_tokens, cost_amount, usage_detail) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)",
            UUID.randomUUID(), org, ctx.projectId(), task.runId(), ctx.nodeExecutionId(), ctx.attemptId(), ctx.cliKind(), usageModel, inputTokens, outputTokens, costAmount, write(finalResult.usage()));
        jdbc.update("UPDATE forgecore.fc_workflow_run SET total_tokens = total_tokens + ?, total_cost = total_cost + ?, updated_at = now() WHERE organization_id = ? AND id = ?",
            inputTokens + outputTokens, costAmount, org, task.runId());
      }
      jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, run_id, metadata) VALUES (?, ?, 'system', ?, ?, 'execution_attempt', ?, ?, ?::jsonb)",
          org, ctx.projectId(), ctx.attemptId(), "agent.execution." + status, ctx.attemptId(), task.runId(), write(finalOutput));
      return new SopActivities.NodeResult(task.key(), finalSuccess ? "succeeded" : "failed", finalOutput);
    });
  }

  private SopActivities.NodeResult executeCommandNode(UUID org, SopActivities.NodeTask task, String nodeType) {
    CommandContext context = loadCommandContext(org, task);
    GitWorkspaceService.WorkspaceContext workspaceContext;
    try {
      workspaceContext = workspaces.prepare(org, context.projectId(), task.runId(), context.attemptId(), context.selectedRepositories());
    } catch (RuntimeException ex) {
      return failed(task.key(), "WORKSPACE_PREPARATION_FAILED", ex.getMessage());
    }
    List<String> commands = resolveCommands(nodeType, task.config(), workspaceContext.workspace());
    Duration timeout = Duration.ofSeconds(longValue(task.config().get("timeoutSeconds"), 600));
    Instant startedAt = Instant.now();
    GitWorkspaceService.CommandResult result = workspaces.runCommands(workspaceContext.workspace(), commands, timeout);
    Instant completedAt = Instant.now();
    String executorType = "test".equals(nodeType) ? "test" : "git".equals(nodeType) ? "git" : "script";
    String checkCode = stringValue(task.config().getOrDefault("checkCode", task.key()));
    boolean success = result.success();
    Map<String,Object> output = new LinkedHashMap<>();
    output.put("summary", result.output().isBlank() ? "Command completed" : result.output());
    output.put("output", result.output());
    output.put("commands", commands);
    output.put("exitCode", result.exitCode());
    output.put("timedOut", result.timedOut());
    output.put("durationMs", result.durationMs());
    output.put("workspacePath", workspaceContext.workspace().toString());
    output.put("workspaceRepositories", workspaceContext.repositories().stream().map(repo -> Map.of("id", repo.repository().id().toString(), "path", repo.relativePath())).toList());
    persistCommandExecution(org, task, context, executorType, commands, success, result.exitCode(), result.timedOut(), result.output(), output, startedAt, completedAt);
    if (Set.of("test","build","quality_gate").contains(nodeType)) {
      recordQualityEvidence(org, task, context, nodeType, checkCode, success, result, output);
    }
    return new SopActivities.NodeResult(task.key(), success ? "succeeded" : "failed", output);
  }

  private SopActivities.NodeResult executeQualityGate(UUID org, SopActivities.NodeTask task) {
    Map<String,Object> config = task.config() == null ? Map.of() : task.config();
    boolean hasExplicitCommands = !commandList(config).isEmpty();
    if (hasExplicitCommands) {
      SopActivities.NodeResult commandResult = executeCommandNode(org, task, "quality_gate");
      if (!"succeeded".equals(commandResult.status())) return commandResult;
    }
    QualityService.QualityReportView report = quality.report(org, task.runId());
    Map<String,Object> output = new LinkedHashMap<>();
    output.put("decision", report.decision().name());
    output.put("blockingFailures", report.blockingFailures());
    output.put("waivedFailures", report.waivedFailures());
    output.put("gatePassed", report.gatePassed());
    output.put("summary", "Quality gate " + report.decision().name() + ", blocking failures " + report.blockingFailures());
    String status = report.gatePassed() ? "succeeded" : "failed";
    return persistSyntheticNode(org, task, "quality_gate", status, output,
        report.gatePassed() ? null : "QUALITY_GATE_FAILED",
        report.gatePassed() ? null : "Quality gate " + report.decision().name() + ", blocking failures " + report.blockingFailures());
  }

  private SopActivities.NodeResult persistSyntheticNode(
      UUID org,
      SopActivities.NodeTask task,
      String nodeType,
      String status,
      Map<String,Object> output,
      String errorCode,
      String errorMessage) {
    Map<String,Object> safeOutput = output == null ? Map.of() : output;
    db.inTenant(org, jdbc -> {
      jdbc.update("INSERT INTO forgecore.fc_node_execution(id, organization_id, run_id, node_key, node_type, iteration_no, status, input_snapshot, output_snapshot, error_code, error_message, started_at, completed_at, updated_at) VALUES (?, ?, ?, ?, ?, 0, ?, ?::jsonb, ?::jsonb, ?, ?, now(), now(), now()) ON CONFLICT (run_id, node_key, iteration_no) DO UPDATE SET node_type = EXCLUDED.node_type, status = EXCLUDED.status, input_snapshot = EXCLUDED.input_snapshot, output_snapshot = EXCLUDED.output_snapshot, error_code = EXCLUDED.error_code, error_message = EXCLUDED.error_message, completed_at = now(), updated_at = now()",
          UUID.randomUUID(), org, task.runId(), task.key(), nodeType == null || nodeType.isBlank() ? "node" : nodeType, status,
          write(task.config() == null ? Map.of() : task.config()), write(safeOutput), errorCode, errorMessage == null ? null : truncate(errorMessage));
      return null;
    });
    return new SopActivities.NodeResult(task.key(), status, safeOutput);
  }

  private void persistCommandExecution(
      UUID org,
      SopActivities.NodeTask task,
      CommandContext context,
      String executorType,
      List<String> commands,
      boolean success,
      int exitCode,
      boolean timedOut,
      String commandOutput,
      Map<String,Object> output,
      Instant startedAt,
      Instant completedAt) {
    db.inTenant(org, jdbc -> {
      jdbc.update("INSERT INTO forgecore.fc_execution_attempt(id, organization_id, node_execution_id, attempt_no, executor_type, executor_name, status, output_summary, started_at, completed_at, error_code, error_message) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)",
          context.attemptId(), org, context.nodeExecutionId(), context.attemptNo(), executorType, String.join(" ; ", commands),
          success ? "succeeded" : timedOut ? "timeout" : "failed", write(output),
          java.sql.Timestamp.from(startedAt), java.sql.Timestamp.from(completedAt),
          success ? null : "COMMAND_EXECUTION_FAILED", success ? null : truncate(commandOutput));
      jdbc.update("UPDATE forgecore.fc_node_execution SET status = ?, output_snapshot = ?::jsonb, error_code = ?, error_message = ?, completed_at = now(), updated_at = now() WHERE id = ?",
          success ? "succeeded" : "failed", write(output), success ? null : "COMMAND_EXECUTION_FAILED", success ? null : truncate(commandOutput), context.nodeExecutionId());
      jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, run_id, metadata) VALUES (?, ?, 'system', ?, ?, 'execution_attempt', ?, ?, ?::jsonb)",
          org, context.projectId(), context.attemptId(), "node.command." + (success ? "succeeded" : "failed"), context.attemptId(), task.runId(), write(output));
      return null;
    });
  }

  private void recordQualityEvidence(
      UUID org,
      SopActivities.NodeTask task,
      CommandContext context,
      String nodeType,
      String checkCode,
      boolean success,
      GitWorkspaceService.CommandResult result,
      Map<String,Object> output) {
    String status = success ? "passed" : result.timedOut() ? "error" : "failed";
    Map<String,Object> details = new LinkedHashMap<>();
    details.put("commands", output.get("commands"));
    details.put("exitCode", result.exitCode());
    details.put("durationMs", result.durationMs());
    details.put("output", truncate(result.output()));
    String checkName = checkCode == null || checkCode.isBlank() ? task.key() : checkCode;
    try {
      if ("test".equals(nodeType) || "quality_gate".equals(nodeType)) {
        quality.recordExecution(org, context.actor(), new QualityService.ExecutionRequest(
            context.projectId(), task.runId(), null, "test".equals(nodeType) ? "automated" : "quality_gate",
            status, result.durationMs(), null, null, details, Instant.now().minusMillis(result.durationMs()), Instant.now()));
      }
      quality.recordCheck(org, context.actor(), new QualityService.CheckRequest(
          context.projectId(), task.runId(), context.nodeExecutionId(), null, checkName,
          success ? "passed" : "failed", true, success ? "Command passed" : "Command failed", null, details));
    } catch (RuntimeException ignored) {
      // The node output still records command evidence even if quality metadata cannot be attached.
    }
  }

  private CommandContext loadCommandContext(UUID org, SopActivities.NodeTask task) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> run = jdbc.queryForMap("SELECT project_id, started_by, input_snapshot::text AS input_snapshot FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ?", org, task.runId());
      UUID projectId = (UUID) run.get("project_id");
      UUID actor = asUuid(run.get("started_by"));
      Map<String,Object> input = readMap(String.valueOf(run.getOrDefault("input_snapshot", "{}")));
      UUID nodeExecutionId = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_node_execution(id, organization_id, run_id, node_key, node_type, iteration_no, status, input_snapshot, started_at) VALUES (?, ?, ?, ?, ?, 0, 'running', ?::jsonb, now()) ON CONFLICT (run_id, node_key, iteration_no) DO UPDATE SET status = 'running', started_at = COALESCE(forgecore.fc_node_execution.started_at, now()), updated_at = now()",
          nodeExecutionId, org, task.runId(), task.key(), task.type(), write(task.config()));
      UUID actualNodeId = jdbc.queryForObject("SELECT id FROM forgecore.fc_node_execution WHERE run_id = ? AND node_key = ? AND iteration_no = 0", UUID.class, task.runId(), task.key());
      int attemptNo = jdbc.queryForObject("SELECT COALESCE(MAX(attempt_no),0)+1 FROM forgecore.fc_execution_attempt WHERE node_execution_id = ?", Integer.class, actualNodeId);
      return new CommandContext(projectId, actor, actualNodeId, UUID.randomUUID(), attemptNo, parseUuids(input.get("selectedRepositories")));
    });
  }

  private ExecutionContext loadContext(UUID org, SopActivities.NodeTask task) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> run = jdbc.queryForMap("SELECT project_id, requirement_id, input_snapshot::text AS input_snapshot, started_by FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ?", org, task.runId());
      Map<String,Object> version = jdbc.queryForMap("SELECT executor_type, system_prompt, execution_config::text AS execution_config, model_config_id, output_schema::text AS output_schema, tool_allowlist::text AS tool_allowlist, budget_config::text AS budget_config FROM forgecore.fc_agent_version WHERE organization_id = ? AND id = ?", org, task.agentVersionId());
      Map<String,Object> executionConfig = readMap(String.valueOf(version.getOrDefault("execution_config", "{}")));
      String cliKind = normalizeCliKind(stringValue(executionConfig.getOrDefault("cliKind", "codex")));
      String modelCode = null;
      if (version.get("model_config_id") instanceof UUID modelConfigId) {
        modelCode = jdbc.query("SELECT model_code FROM forgecore.fc_model_config WHERE organization_id = ? AND id = ?", (rs, row) -> rs.getString(1), org, modelConfigId).stream().findFirst().orElse(null);
      }
      if (modelCode == null) {
        List<String> routed = jdbc.query("SELECT mc.model_code FROM forgecore.fc_model_config mc JOIN forgecore.fc_model_provider mp ON mp.id = mc.provider_id AND mp.organization_id = mc.organization_id WHERE mc.organization_id = ? AND mc.status = 'active' AND mp.status = 'active' ORDER BY mc.created_at LIMIT 1", (rs, row) -> rs.getString(1), org);
        if (!routed.isEmpty()) modelCode = routed.getFirst();
      }
      UUID projectId = (UUID) run.get("project_id");
      Map<String,Object> project = jdbc.queryForMap("SELECT name, description, frontend_stack::text AS frontend_stack, backend_stack::text AS backend_stack, database_stack::text AS database_stack, build_config::text AS build_config, development_rules FROM forgecore.fc_project WHERE organization_id = ? AND id = ?", org, projectId);
      String projectContext = buildProjectContext(project);
      UUID requirementId = asUuid(run.get("requirement_id"));
      UUID actor = asUuid(run.get("started_by"));
      String requirementContext = loadRequirementContext(jdbc, org, requirementId);
      String previousOutputs = loadPreviousNodeOutputs(jdbc, org, task.runId(), task.key());
      Map<String,Object> budgetConfig = readMap(String.valueOf(version.getOrDefault("budget_config", "{}")));
      long tokenBudget = longValue(task.config().get("maxTokens"), longValue(budgetConfig.get("maxTokens"), 0));
      BigDecimal costBudget = decimal(firstNonNull(task.config().get("maxCost"), firstNonNull(budgetConfig.get("maxCostUsd"), budgetConfig.get("maxCost"))));
      String secretRef = resolveSecretRef(jdbc, org, projectId, actor, cliKind);
      UUID nodeExecutionId = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_node_execution(id, organization_id, run_id, node_key, node_type, iteration_no, status, input_snapshot, started_at) VALUES (?, ?, ?, ?, 'agent', 0, 'running', ?::jsonb, now()) ON CONFLICT (run_id, node_key, iteration_no) DO UPDATE SET status = 'running', started_at = COALESCE(forgecore.fc_node_execution.started_at, now()), updated_at = now()",
          nodeExecutionId, org, task.runId(), task.key(), write(task.config()));
      UUID nodeId = jdbc.queryForObject("SELECT id FROM forgecore.fc_node_execution WHERE run_id = ? AND node_key = ? AND iteration_no = 0", UUID.class, task.runId(), task.key());
      int attemptNo = jdbc.queryForObject("SELECT COALESCE(MAX(attempt_no),0)+1 FROM forgecore.fc_execution_attempt WHERE node_execution_id = ?", Integer.class, nodeId);
      return new ExecutionContext(
          projectId,
          requirementId,
          actor,
          nodeId,
          UUID.randomUUID(),
          attemptNo,
          stringValue(version.get("executor_type")),
          stringValue(version.get("system_prompt")),
          executionConfig,
          cliKind,
          modelCode,
          task,
          secretRef,
          String.valueOf(run.getOrDefault("input_snapshot", "{}")),
          readMap(String.valueOf(version.getOrDefault("output_schema", "{}"))),
          readStringList(String.valueOf(version.getOrDefault("tool_allowlist", "[]"))),
          projectContext,
          requirementContext,
          previousOutputs,
          tokenBudget,
          costBudget);
    });
  }

  private String buildAgentPrompt(ExecutionContext ctx, Map<String,Object> input, GitWorkspaceService.WorkspaceContext workspace) {
    StringBuilder prompt = new StringBuilder();
    prompt.append("You are executing a real software delivery node in ForgeCore.\n");
    prompt.append("Work inside the provided repository workspace. When code changes are required, edit the real files and leave the repository in a working state; do not only return a plan. Use apply_patch or non-interactive shell commands for file creation and edits; avoid interactive/PTY write_stdin loops because they are slow and can truncate large files.\n\n");
    prompt.append("Node: ").append(ctx.task().key()).append("\n");
    if (!ctx.requirementContext().isBlank()) prompt.append("\nRequirement context:\n").append(ctx.requirementContext()).append('\n');
    String userRequest = firstNonBlank(stringValue(input.get("prompt")), stringValue(input.get("description")));
    if (userRequest != null && !userRequest.isBlank()) prompt.append("\nUser request:\n").append(userRequest).append('\n');
    Object nodePrompt = ctx.task().config().get("taskPrompt");
    if (nodePrompt == null) nodePrompt = ctx.task().config().get("prompt");
    if (nodePrompt != null && !String.valueOf(nodePrompt).isBlank()) prompt.append("\nNode instructions:\n").append(nodePrompt).append('\n');
    String role = stringValue(ctx.task().config().get("role"));
    if ("analysis".equalsIgnoreCase(role) || "design".equalsIgnoreCase(role)) {
      prompt.append("\nThis node produces analysis and requirements. Return valid JSON when possible: {\"prdMarkdown\":\"...\",\"userStories\":[...],\"acceptanceCriteria\":[...],\"openQuestions\":[...]}.\n");
    } else if ("implementation".equalsIgnoreCase(role) || "developer".equalsIgnoreCase(role)) {
      prompt.append("\nThis node implements the requested product. Build a runnable project in the repository, including a clear README, package metadata, and automated tests when the stack supports them. Run the available checks before returning.\n");
    } else if ("review".equalsIgnoreCase(role)) {
      prompt.append("\nThis node reviews the current workspace changes and reports concrete findings and acceptance status.\n");
    }
    if (!ctx.previousOutputs().isBlank()) prompt.append("\nPrevious node outputs:\n").append(ctx.previousOutputs()).append('\n');
    Object feedback = input.get("feedback");
    if (feedback != null && !String.valueOf(feedback).isBlank()) prompt.append("\nReview feedback to address:\n").append(feedback).append('\n');
    if (!ctx.projectContext().isBlank()) prompt.append("\nProject technical context:\n").append(ctx.projectContext()).append('\n');
    if (workspace.repositories().size() > 1) {
      prompt.append("\nRepositories in workspace:\n");
      workspace.repositories().forEach(repo -> prompt.append("- ").append(repo.relativePath()).append('\n'));
    }
    return prompt.toString();
  }

  private String loadRequirementContext(JdbcTemplate jdbc, UUID org, UUID requirementId) {
    if (requirementId == null) return "";
    List<Map<String,Object>> rows = jdbc.queryForList("SELECT title, requirement_type, priority, status, current_version_no FROM forgecore.fc_requirement WHERE organization_id = ? AND id = ?", org, requirementId);
    if (rows.isEmpty()) return "";
    Map<String,Object> row = rows.getFirst();
    StringBuilder out = new StringBuilder();
    out.append("Title: ").append(row.get("title")).append('\n');
    out.append("Type: ").append(row.get("requirement_type")).append("; Priority: ").append(row.get("priority")).append("; Status: ").append(row.get("status")).append('\n');
    List<Map<String,Object>> versions = jdbc.queryForList("SELECT raw_input::text AS raw_input, prd_markdown, acceptance_criteria::text AS acceptance_criteria FROM forgecore.fc_requirement_version WHERE organization_id = ? AND requirement_id = ? ORDER BY version_no DESC LIMIT 1", org, requirementId);
    if (!versions.isEmpty()) {
      Map<String,Object> version = versions.getFirst();
      if (version.get("raw_input") != null) out.append("Raw input: ").append(truncate(String.valueOf(version.get("raw_input")), 5000)).append('\n');
      if (version.get("prd_markdown") != null && !String.valueOf(version.get("prd_markdown")).isBlank()) out.append("Current PRD:\n").append(truncate(String.valueOf(version.get("prd_markdown")), 8000)).append('\n');
      if (version.get("acceptance_criteria") != null) out.append("Acceptance criteria: ").append(truncate(String.valueOf(version.get("acceptance_criteria")), 3000)).append('\n');
    }
    return out.toString();
  }

  private String loadPreviousNodeOutputs(JdbcTemplate jdbc, UUID org, UUID runId, String currentNodeKey) {
    List<Map<String,Object>> rows = jdbc.queryForList(
        "SELECT node_key, node_type, output_snapshot::text AS output_snapshot FROM forgecore.fc_node_execution WHERE organization_id = ? AND run_id = ? AND node_key <> ? AND status = 'succeeded' ORDER BY completed_at NULLS LAST, created_at",
        org, runId, currentNodeKey);
    StringBuilder out = new StringBuilder();
    for (Map<String,Object> row : rows) {
      Map<String,Object> output = readMap(String.valueOf(row.getOrDefault("output_snapshot", "{}")));
      Object summary = output.getOrDefault("summary", output.get("message"));
      if (summary == null) continue;
      out.append("- ").append(row.get("node_key")).append(" (").append(row.get("node_type")).append("): ").append(truncate(String.valueOf(summary), 3500)).append('\n');
    }
    return out.toString();
  }

  private String resolveSecretRef(JdbcTemplate jdbc, UUID org, UUID projectId, UUID actor, String cliKind) {
    List<String> refs = jdbc.queryForList(
        "SELECT secret_ref FROM forgecore.fc_credential_binding WHERE organization_id = ? AND binding_type = 'agent_cli' AND (provider_kind = ? OR (? = 'deepseek-harness' AND provider_kind = 'dsh')) AND status = 'active' AND (expires_at IS NULL OR expires_at > now()) AND (project_id = ? OR project_id IS NULL) AND (user_id IS NULL OR user_id = ?) ORDER BY CASE WHEN provider_kind = ? THEN 0 WHEN user_id = ? THEN 1 WHEN project_id = ? THEN 2 ELSE 3 END LIMIT 1",
        String.class, org, cliKind, cliKind, projectId, actor, cliKind, actor, projectId);
    return refs.isEmpty() ? null : refs.getFirst();
  }

  private List<UUID> createConfiguredArtifacts(UUID org, ExecutionContext ctx, RunnerResult result) {
    Object configured = ctx.task().config().get("outputArtifactType");
    if (configured == null || String.valueOf(configured).isBlank()) return List.of();
    ArtifactType type = ArtifactType.from(String.valueOf(configured));
    String summary = result.summary() == null ? "" : result.summary();
    Map<String,Object> metadata = new LinkedHashMap<>();
    if (ctx.task().config().get("artifactMetadata") instanceof Map<?,?> supplied) supplied.forEach((key, value) -> metadata.put(String.valueOf(key), value));
    Map<String,Object> parsed = parseJsonObject(summary);
    String contentText = summary;
    switch (type) {
      case REQUIREMENT_PRD -> {
        String markdown = parsed != null && parsed.get("prdMarkdown") != null ? String.valueOf(parsed.get("prdMarkdown")) : summary;
        contentText = markdown;
        metadata.put("prdMarkdown", markdown);
        metadata.put("prdJson", parsed == null ? Map.of("raw", summary) : parsed);
      }
      case PRODUCT_PAGE_SPEC, UI_DESIGN_SYSTEM, UI_PAGE_IMPL, ARCHITECTURE_MD, DEVELOPMENT_TASKS, TEST_REPORT, DELIVERY_REPORT -> {
        if (parsed != null) metadata.putAll(parsed);
        if (type == ArtifactType.TEST_REPORT) { metadata.putIfAbsent("status", "generated"); metadata.putIfAbsent("summary", summary); }
        if (type == ArtifactType.DELIVERY_REPORT) { metadata.putIfAbsent("version", "unversioned"); metadata.putIfAbsent("summary", summary); }
        if (type == ArtifactType.ARCHITECTURE_MD) metadata.putIfAbsent("modules", List.of(sourceBranch(ctx)));
      }
      case PROTOTYPE_HTML -> metadata.putIfAbsent("entryFile", "prototype.html");
      case DATABASE_SCHEMA_SQL -> { metadata.putIfAbsent("migrationId", ctx.attemptId().toString()); metadata.putIfAbsent("dialect", "postgresql"); }
      case OPENAPI_YAML -> metadata.putIfAbsent("openapiVersion", "3.1.0");
      case ERD_MERMAID -> metadata.putIfAbsent("schemaVersion", "1.0");
    }
    String contentType = switch (type) {
      case PROTOTYPE_HTML -> "text/html";
      case DATABASE_SCHEMA_SQL -> "application/sql";
      case OPENAPI_YAML -> "application/yaml";
      case REQUIREMENT_PRD, ARCHITECTURE_MD, ERD_MERMAID -> "text/markdown";
      default -> "application/json";
    };
    String artifactKey = String.valueOf(ctx.task().config().getOrDefault("artifactKey", "node." + ctx.task().key() + "." + type.apiValue()));
    String name = String.valueOf(ctx.task().config().getOrDefault("artifactName", ctx.task().key() + " " + type.apiValue()));
    ArtifactView artifact = artifacts.create(org, ctx.actor(), ctx.projectId(), ctx.requirementId(), ctx.task().runId(), null,
        type.apiValue(), artifactKey, name, contentType, contentText.getBytes(StandardCharsets.UTF_8), metadata, ctx.task().key());
    if (type == ArtifactType.REQUIREMENT_PRD && ctx.requirementId() != null) {
      Map<String,Object> document = parsed == null ? new LinkedHashMap<>(metadata) : new LinkedHashMap<>(parsed);
      metadata.forEach((key, value) -> {
        if (!"prdJson".equals(key) && !"prdMarkdown".equals(key)) document.putIfAbsent(key, value);
      });
      requirements.recordAnalysis(org, ctx.actor(), ctx.requirementId(), contentText, document,
          asList(document.get("userStories")), asList(document.get("acceptanceCriteria")),
          asList(document.get("openQuestions")), asMap(document.get("qualitySummary")), ctx.task().runId());
    }
    return List.of(artifact.id());
  }

  private Map<String,Object> parseJsonObject(String value) {
    if (value == null || value.isBlank()) return null;
    String candidate = value.trim();
    if (candidate.startsWith("```")) {
      int firstLine = candidate.indexOf('\n');
      if (firstLine >= 0) candidate = candidate.substring(firstLine + 1);
      if (candidate.endsWith("```")) candidate = candidate.substring(0, candidate.length() - 3);
      candidate = candidate.trim();
    }
    int start = candidate.indexOf('{');
    int end = candidate.lastIndexOf('}');
    if (start < 0 || end <= start) return null;
    candidate = candidate.substring(start, end + 1);
    try {
      JsonNode node = json.readTree(candidate);
      if (node == null || !node.isObject()) return null;
      return json.convertValue(node, MAP);
    } catch (Exception ex) {
      return null;
    }
  }

  private List<String> resolveCommands(String nodeType, Map<String,Object> config, Path workspace) {
    List<String> configured = commandList(config);
    if (!configured.isEmpty()) return configured;
    if ("git".equals(nodeType)) return List.of("git status --short");
    if ("test".equals(nodeType)) {
      if (hasPackageScript(workspace, "test")) return List.of("npm test");
      if (hasTestFiles(workspace)) return List.of("node --test");
      return List.of("git status --short");
    }
    if ("build".equals(nodeType)) {
      if (hasPackageScript(workspace, "build")) return List.of("npm run build");
      return List.of("git status --short");
    }
    if ("quality_gate".equals(nodeType)) {
      if (hasPackageScript(workspace, "test")) return List.of("npm test");
      return List.of();
    }
    return List.of("git status --short");
  }

  private List<String> commandList(Map<String,Object> config) {
    if (config == null) return List.of();
    Object commands = config.get("commands");
    if (commands instanceof List<?> list) {
      List<String> result = new ArrayList<>();
      for (Object item : list) if (item != null && !String.valueOf(item).isBlank()) result.add(String.valueOf(item));
      if (!result.isEmpty()) return List.copyOf(result);
    }
    Object command = config.get("command");
    if (command != null && !String.valueOf(command).isBlank()) return List.of(String.valueOf(command));
    return List.of();
  }

  private boolean hasPackageScript(Path workspace, String scriptName) {
    Path packageJson = workspace.resolve("package.json");
    if (!Files.exists(packageJson)) return false;
    try {
      JsonNode root = json.readTree(Files.readString(packageJson, StandardCharsets.UTF_8));
      JsonNode script = root.path("scripts").path(scriptName);
      return script.isTextual() && !script.asText().isBlank() && !script.asText().toLowerCase(Locale.ROOT).contains("no test specified");
    } catch (Exception ex) {
      return false;
    }
  }

  private boolean hasTestFiles(Path workspace) {
    try (Stream<Path> paths = Files.walk(workspace, 4)) {
      return paths.anyMatch(path -> {
        if (!Files.isRegularFile(path)) return false;
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".test.js") || name.endsWith(".test.mjs") || name.endsWith(".spec.js") || name.endsWith(".spec.mjs");
      });
    } catch (Exception ex) {
      return false;
    }
  }

  private SopActivities.NodeResult finishFailure(UUID org, SopActivities.NodeTask task, ExecutionContext ctx, String message, Map<String,Object> output) {
    Map<String,Object> details = new LinkedHashMap<>(output);
    details.put("message", message);
    db.inTenant(org, jdbc -> {
      jdbc.update("UPDATE forgecore.fc_execution_attempt SET status = 'failed', error_code = 'WORKSPACE_PREPARATION_FAILED', error_message = ?, completed_at = now() WHERE id = ?", message, ctx.attemptId());
      jdbc.update("UPDATE forgecore.fc_node_execution SET status = 'failed', error_code = 'WORKSPACE_PREPARATION_FAILED', error_message = ?, completed_at = now(), updated_at = now() WHERE id = ?", message, ctx.nodeExecutionId());
      return null;
    });
    return new SopActivities.NodeResult(task.key(), "failed", details);
  }

  private List<UUID> parseUuids(Object value) {
    if (!(value instanceof List<?> list)) return List.of();
    List<UUID> ids = new ArrayList<>();
    for (Object item : list) {
      try { ids.add(item instanceof UUID uuid ? uuid : UUID.fromString(String.valueOf(item))); } catch (Exception ignored) {}
    }
    return ids;
  }

  private SopActivities.NodeResult failed(String key, String code, String message) {
    return new SopActivities.NodeResult(key, "failed", Map.of("errorCode", code, "message", message == null ? code : message));
  }

  private SopActivities.NodeResult failContext(UUID org, ExecutionContext ctx, String code, String message) {
    Map<String,Object> output = new LinkedHashMap<>();
    output.put("errorCode", code);
    output.put("message", message);
    db.inTenant(org, jdbc -> {
      jdbc.update("INSERT INTO forgecore.fc_execution_attempt(id, organization_id, node_execution_id, attempt_no, executor_type, executor_name, agent_version_id, model_code, status, output_summary, error_code, error_message, started_at, completed_at) VALUES (?, ?, ?, ?, 'cli', ?, ?, ?, 'failed', ?::jsonb, ?, ?, now(), now()) ON CONFLICT (node_execution_id, attempt_no) DO UPDATE SET status = 'failed', error_code = EXCLUDED.error_code, error_message = EXCLUDED.error_message, completed_at = now()",
          ctx.attemptId(), org, ctx.nodeExecutionId(), ctx.attemptNo(), ctx.cliKind(), ctx.task().agentVersionId(), ctx.modelCode(), write(output), code, message);
      jdbc.update("UPDATE forgecore.fc_node_execution SET status = 'failed', output_snapshot = ?::jsonb, error_code = ?, error_message = ?, completed_at = now(), updated_at = now() WHERE id = ?",
          write(output), code, message, ctx.nodeExecutionId());
      return null;
    });
    return failed(ctx.task().key(), code, message);
  }

  private Map<String,Object> readMap(String value) {
    try { return value == null || value.isBlank() ? Map.of() : json.readValue(value, MAP); }
    catch (Exception ex) { return Map.of(); }
  }

  private String write(Object value) {
    try { return json.writeValueAsString(value == null ? Map.of() : value); }
    catch (Exception ex) { throw new IllegalArgumentException(ex); }
  }

  private static Object firstNonNull(Object first, Object second) { return first != null ? first : second; }
  private static BigDecimal decimal(Object value) {
    if (value instanceof BigDecimal decimal) return decimal;
    try { return value == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(value)); }
    catch (Exception ex) { return BigDecimal.ZERO; }
  }
  private static long longValue(Object value, long fallback) {
    if (value instanceof Number number) return number.longValue();
    try { return value == null ? fallback : Long.parseLong(String.valueOf(value)); }
    catch (Exception ex) { return fallback; }
  }
  private static String stringValue(Object value) { return value == null ? null : String.valueOf(value); }
  private static UUID asUuid(Object value) {
    if (value instanceof UUID uuid) return uuid;
    try { return value == null ? null : UUID.fromString(String.valueOf(value)); }
    catch (Exception ex) { return null; }
  }
  private static String truncate(String value) { return truncate(value, 12000); }
  private static String truncate(String value, int limit) {
    if (value == null) return "";
    return value.length() <= limit ? value : value.substring(0, limit);
  }
  private static String firstNonBlank(String first, String second) {
    if (first != null && !first.isBlank()) return first;
    return second == null || second.isBlank() ? null : second;
  }
  private static String normalizeCliKind(String value) {
    if (value == null || value.isBlank()) return "codex";
    String normalized = value.trim().toLowerCase(Locale.ROOT);
    if ("dsh".equals(normalized) || "deepseek_harness".equals(normalized) || "deepseek".equals(normalized)) return "deepseek-harness";
    return normalized;
  }
  private static String sourceBranch(ExecutionContext ctx) { return "run/" + ctx.task().runId(); }
  private static List<Object> asList(Object value) { return value instanceof List<?> list ? new ArrayList<>(list) : List.of(); }
  private static Map<String,Object> asMap(Object value) {
    if (!(value instanceof Map<?,?> map)) return Map.of();
    Map<String,Object> result = new LinkedHashMap<>();
    map.forEach((key, item) -> result.put(String.valueOf(key), item));
    return result;
  }
  private static String buildProjectContext(Map<String,Object> project) {
    StringBuilder out = new StringBuilder();
    out.append("name=").append(project.get("name")).append("; frontendStack=").append(project.get("frontend_stack"))
        .append("; backendStack=").append(project.get("backend_stack")).append("; databaseStack=").append(project.get("database_stack"))
        .append("; buildConfig=").append(project.get("build_config"));
    Object rules = project.get("development_rules");
    if (rules != null && !String.valueOf(rules).isBlank()) out.append("; developmentRules=").append(rules);
    return out.toString();
  }
  private static List<String> readStringList(String value) {
    try {
      List<?> parsed = new ObjectMapper().readValue(value == null || value.isBlank() ? "[]" : value, List.class);
      List<String> result = new ArrayList<>();
      for (Object item : parsed) result.add(String.valueOf(item));
      return List.copyOf(result);
    } catch (Exception ex) { return List.of(); }
  }
  private record ExecutionContext(
      UUID projectId,
      UUID requirementId,
      UUID actor,
      UUID nodeExecutionId,
      UUID attemptId,
      int attemptNo,
      String executorType,
      String systemPrompt,
      Map<String,Object> config,
      String cliKind,
      String modelCode,
      SopActivities.NodeTask task,
      String secretRef,
      String runInput,
      Map<String,Object> outputSchema,
      List<String> toolAllowlist,
      String projectContext,
      String requirementContext,
      String previousOutputs,
      long tokenBudget,
      BigDecimal costBudget
  ) {}
  private record CommandContext(
      UUID projectId,
      UUID actor,
      UUID nodeExecutionId,
      UUID attemptId,
      int attemptNo,
      List<UUID> selectedRepositories
  ) {}
}

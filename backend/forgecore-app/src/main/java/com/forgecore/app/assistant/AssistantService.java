package com.forgecore.app.assistant;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.common.ApiMaps;
import com.forgecore.app.executor.RunnerLauncher;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.app.requirement.RequirementDetail;
import com.forgecore.app.requirement.RequirementService;
import com.forgecore.app.run.RunService;
import com.forgecore.runner.CliDetection;
import com.forgecore.runner.CodexCliProvider;
import com.forgecore.runner.DeepSeekHarnessCliProvider;
import com.forgecore.runner.RunnerResult;
import com.forgecore.runner.RunnerTask;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AssistantService {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private static final String MAIN_BOT_PROMPT = "你是 ForgeCore 的 Main Bot，帮助用户把想法澄清成可执行的软件研发任务。你会结合当前项目技术栈和对话历史，用简洁中文回答；明确范围、验收标准、风险和下一步。不要声称已经创建任务或运行流程，除非平台确实执行了对应动作。";
  private static final String TASK_EXTRACT_PROMPT = "你是任务整理 Agent。请把下面的项目对话整理成一条可执行任务，只输出一个 JSON 对象，字段为 title、requirementKey、requirementType(feature/product/bug/tech_debt/change)、priority(critical/high/medium/low)、description、acceptanceCriteria 数组、userStories 数组。不要输出 Markdown 代码块或额外解释。";
  private final TenantDatabase db;
  private final ObjectMapper json;
  private final RunnerLauncher launcher;
  private final RequirementService requirements;
  private final RunService runs;
  private final String workspaceRoot;
  private final String codexBinary;
  private final String deepSeekBinary;

  public AssistantService(
      TenantDatabase db,
      ObjectMapper json,
      RunnerLauncher launcher,
      RequirementService requirements,
      RunService runs,
      @Value("${forgecore.executor.workspace-root:./.forgecore-data/workspaces}") String workspaceRoot,
      @Value("${forgecore.executor.codex-binary:codex}") String codexBinary,
      @Value("${forgecore.executor.deepseek-binary:dsh}") String deepSeekBinary) {
    this.db = db;
    this.json = json;
    this.launcher = launcher;
    this.requirements = requirements;
    this.runs = runs;
    this.workspaceRoot = workspaceRoot;
    this.codexBinary = codexBinary;
    this.deepSeekBinary = deepSeekBinary;
  }

  public List<CapabilityView> capabilities() {
    CliDetection codex = new CodexCliProvider(json).detect(codexBinary);
    CliDetection dsh = new DeepSeekHarnessCliProvider(json).detect(deepSeekBinary);
    boolean codexAuth = hostCodexAuth();
    boolean dshAuth = !blank(System.getenv("FORGECORE_DEEPSEEK_API_KEY"))
        || !blank(System.getenv("DEEPSEEK_API_KEY"))
        || Files.exists(Path.of(System.getProperty("user.home"), ".dsh"));
    return List.of(
        new CapabilityView("codex", "Codex CLI", codex.available(), codex.version(), codex.message(), codexAuth, "codex"),
        new CapabilityView("deepseek-harness", "DeepSeek Harness", dsh.available(), dsh.version(), dsh.message(), dshAuth, "dsh"));
  }

  public List<CliModelCatalogView> cliModels(UUID org) {
    LinkedHashMap<String, ModelOptionView> codexModels = new LinkedHashMap<>();
    CodexCatalogInfo codexCatalog = readCodexCatalogInfo();
    for (ModelOptionView option : codexCatalog.models()) codexModels.putIfAbsent(option.modelCode(), option);
    int catalogCount = codexModels.size();
    for (ModelOptionView option : configuredModels(org, "codex", codexModels.isEmpty())) codexModels.putIfAbsent(option.modelCode(), option);
    String codexDefault = firstNonBlank(codexCatalog.defaultModel(), codexModels.keySet().stream().findFirst().orElse(null));
    if (!blank(codexDefault)) codexModels.putIfAbsent(codexDefault, new ModelOptionView(codexDefault, codexDefault, "Codex CLI 默认模型"));
    String codexSource = catalogCount > 0 && codexModels.size() > catalogCount
        ? "Codex CLI 模型目录 + 模型配置"
        : catalogCount > 0 ? "Codex CLI 模型目录" : "已配置模型";

    List<ModelOptionView> dshModels = configuredModels(org, "deepseek-harness", true);
    String dshDefault = firstNonBlank(System.getenv("FORGECORE_DEEPSEEK_MODEL"), dshModels.isEmpty() ? null : dshModels.getFirst().modelCode());
    if (!blank(dshDefault) && dshModels.stream().noneMatch(option -> dshDefault.equals(option.modelCode()))) {
      dshModels = new ArrayList<>(dshModels);
      dshModels.add(0, new ModelOptionView(dshDefault, dshDefault, "DeepSeek Harness 默认模型"));
    }
    return List.of(
        new CliModelCatalogView("codex", codexDefault, List.copyOf(codexModels.values()), codexSource),
        new CliModelCatalogView("deepseek-harness", dshDefault, List.copyOf(dshModels), "已配置模型"));
  }

  private List<ModelOptionView> configuredModels(UUID org, String cliKind, boolean fallbackToAll) {
    return db.inTenant(org, jdbc -> {
      List<Map<String,Object>> rows = jdbc.queryForList("""
          SELECT mc.model_code, mc.display_name, mp.provider_code, mp.config::text AS provider_config
          FROM forgecore.fc_model_config mc
          JOIN forgecore.fc_model_provider mp ON mp.organization_id = mc.organization_id AND mp.id = mc.provider_id
          WHERE mc.organization_id = ? AND mc.status = 'active' AND mp.status = 'active'
          ORDER BY mc.created_at, mc.id
          """, org);
      LinkedHashMap<String, ModelOptionView> result = new LinkedHashMap<>();
      for (Map<String,Object> row : rows) {
        if (!matchesCli(row, cliKind)) continue;
        addConfiguredModel(result, row);
      }
      if (result.isEmpty() && fallbackToAll) {
        for (Map<String,Object> row : rows) addConfiguredModel(result, row);
      }
      return List.copyOf(result.values());
    });
  }

  private static void addConfiguredModel(Map<String,ModelOptionView> result, Map<String,Object> row) {
    String code = stringValue(row.get("model_code"));
    if (blank(code)) return;
    String display = firstNonBlank(stringValue(row.get("display_name")), code);
    String provider = stringValue(row.get("provider_code"));
    result.putIfAbsent(code, new ModelOptionView(code, display, blank(provider) ? "模型配置" : "模型配置 · " + provider));
  }

  private static boolean matchesCli(Map<String,Object> row, String cliKind) {
    String fingerprint = (String.valueOf(row.getOrDefault("provider_code", "")) + " " + String.valueOf(row.getOrDefault("provider_config", ""))).toLowerCase(Locale.ROOT);
    if ("deepseek-harness".equals(cliKind)) return fingerprint.contains("dsh") || fingerprint.contains("deepseek");
    return fingerprint.contains("codex") || fingerprint.contains("openai");
  }

  private CodexCatalogInfo readCodexCatalogInfo() {
    Path config = codexConfigPath();
    String defaultModel = configValue(config, "model");
    String catalogReference = firstNonBlank(System.getenv("FORGECORE_CODEX_MODEL_CATALOG"), configValue(config, "model_catalog_json"));
    List<ModelOptionView> models = readCodexModelCatalog(catalogReference);
    return new CodexCatalogInfo(defaultModel, models, models.isEmpty() ? null : "Codex CLI 模型目录");
  }

  private static Path codexConfigPath() {
    String home = firstNonBlank(System.getenv("CODEX_HOME"), System.getenv("FORGECORE_CODEX_HOME"), Path.of(System.getProperty("user.home"), ".codex").toString());
    return Path.of(home == null ? "." : home).resolve("config.toml");
  }

  private static String configValue(Path path, String key) {
    if (path == null || !Files.isRegularFile(path)) return null;
    try {
      for (String line : Files.readAllLines(path)) {
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
        int equals = trimmed.indexOf('=');
        if (equals <= 0 || !key.equals(trimmed.substring(0, equals).trim())) continue;
        String raw = trimmed.substring(equals + 1).trim();
        if (raw.startsWith("'")) {
          int end = raw.indexOf((char) 39, 1);
          return end > 0 ? raw.substring(1, end) : raw.substring(1);
        }
        if (raw.startsWith(String.valueOf((char) 34))) {
          int end = raw.indexOf((char) 34, 1);
          return end > 0 ? raw.substring(1, end) : raw.substring(1);
        }
        int comment = raw.indexOf(" #");
        if (comment >= 0) raw = raw.substring(0, comment).trim();
        return raw;
      }
    } catch (Exception ignored) {}
    return null;
  }

  private List<ModelOptionView> readCodexModelCatalog(String reference) {
    if (blank(reference)) return List.of();
    try {
      String raw;
      if (reference.trim().startsWith("{")) {
        raw = reference;
      } else {
        Path path = Path.of(reference.trim());
        if (!Files.isRegularFile(path)) return List.of();
        raw = Files.readString(path);
      }
      JsonNode root = json.readTree(raw);
      JsonNode list = root == null ? null : root.isArray() ? root : root.has("models") ? root.get("models") : root.get("data");
      if (list == null || !list.isArray()) return List.of();
      LinkedHashMap<String, ModelOptionView> result = new LinkedHashMap<>();
      for (JsonNode node : list) {
        if (node == null || !node.isObject()) continue;
        String visibility = jsonText(node, "visibility");
        if (!blank(visibility) && !"list".equalsIgnoreCase(visibility)) continue;
        String code = firstNonBlank(jsonText(node, "slug"), jsonText(node, "id"), jsonText(node, "model_code"), jsonText(node, "modelCode"));
        if (blank(code)) continue;
        String display = firstNonBlank(jsonText(node, "display_name"), jsonText(node, "displayName"), jsonText(node, "name"), code);
        String description = firstNonBlank(jsonText(node, "description"), "Codex CLI 可用模型");
        result.putIfAbsent(code, new ModelOptionView(code, display, description));
      }
      return List.copyOf(result.values());
    } catch (Exception ignored) {
      return List.of();
    }
  }

  private static String jsonText(JsonNode node, String field) {
    JsonNode child = node.get(field);
    return child == null || child.isNull() ? null : child.asText();
  }

  public List<Map<String,Object>> listConversations(UUID org, UUID userId, boolean admin, UUID projectId) {
    return db.inTenant(org, jdbc -> {
      StringBuilder sql = new StringBuilder(
          "SELECT s.id, s.project_id, s.user_id, s.title, s.executor_kind, s.model_code, s.status, s.created_at, s.updated_at, "
              + "(SELECT count(*) FROM forgecore.fc_conversation_message m WHERE m.organization_id = s.organization_id AND m.session_id = s.id) AS message_count, "
              + "(SELECT r.id FROM forgecore.fc_requirement r WHERE r.organization_id = s.organization_id AND r.conversation_session_id = s.id AND r.deleted_at IS NULL ORDER BY r.created_at DESC LIMIT 1) AS requirement_id "
              + "FROM forgecore.fc_conversation_session s WHERE s.organization_id = ? AND s.status = 'active'");
      List<Object> args = new ArrayList<>();
      args.add(org);
      if (projectId != null) {
        sql.append(" AND s.project_id = ?");
        args.add(projectId);
      }
      if (!admin) {
        sql.append(" AND EXISTS (SELECT 1 FROM forgecore.fc_project_member pm WHERE pm.organization_id = s.organization_id AND pm.project_id = s.project_id AND pm.user_id = ?)");
        args.add(userId);
      }
      sql.append(" ORDER BY s.updated_at DESC");
      return ApiMaps.camel(jdbc.queryForList(sql.toString(), args.toArray()));
    });
  }

  public Map<String,Object> createConversation(UUID org, UUID userId, CreateConversation request) {
    if (request == null || request.projectId() == null) throw new IllegalArgumentException("projectId is required");
    String provider = normalizeProvider(request.executorKind());
    return db.inTenant(org, jdbc -> {
      Integer project = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, request.projectId());
      if (project == null || project == 0) throw new IllegalArgumentException("Project not found");
      UUID id = UUID.randomUUID();
      String title = blank(request.title()) ? "新对话" : request.title().trim();
      jdbc.update("INSERT INTO forgecore.fc_conversation_session(id, organization_id, project_id, user_id, title, executor_kind, model_code) VALUES (?, ?, ?, ?, ?, ?, ?)",
          id, org, request.projectId(), userId, title, provider, blank(request.modelCode()) ? null : request.modelCode().trim());
      return detail(jdbc, org, id);
    });
  }

  public Map<String,Object> getConversation(UUID org, UUID conversationId) {
    return db.inTenant(org, jdbc -> detail(jdbc, org, conversationId));
  }

  public Map<String,Object> updateConversation(UUID org, UUID conversationId, UpdateConversation request) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> current = session(jdbc, org, conversationId);
      String title = request != null && !blank(request.title()) ? request.title().trim() : String.valueOf(current.get("title"));
      String provider = request != null && !blank(request.executorKind()) ? normalizeProvider(request.executorKind()) : String.valueOf(current.get("executorKind"));
      String model = request != null && request.modelCode() != null ? (blank(request.modelCode()) ? null : request.modelCode().trim()) : (current.get("modelCode") == null ? null : String.valueOf(current.get("modelCode")));
      jdbc.update("UPDATE forgecore.fc_conversation_session SET title = ?, executor_kind = ?, model_code = ?, updated_at = now() WHERE organization_id = ? AND id = ?",
          title, provider, model, org, conversationId);
      return detail(jdbc, org, conversationId);
    });
  }

  public void deleteConversation(UUID org, UUID conversationId) {
    db.inTenant(org, jdbc -> {
      int updated = jdbc.update("UPDATE forgecore.fc_conversation_session SET status = 'archived', updated_at = now() WHERE organization_id = ? AND id = ? AND status = 'active'", org, conversationId);
      if (updated == 0) throw new IllegalArgumentException("Conversation not found");
      return null;
    });
  }

  public Map<String,Object> sendMessage(UUID org, UUID userId, UUID conversationId, SendMessage request) {
    if (request == null || blank(request.content())) throw new IllegalArgumentException("content is required");
    Map<String,Object> session = db.inTenant(org, jdbc -> session(jdbc, org, conversationId));
    UUID projectId = asUuid(session.get("projectId"));
    String provider = normalizeProvider(stringValue(session.get("executorKind")));
    String model = stringValue(session.get("modelCode"));
    String content = request.content().trim();
    db.inTenant(org, jdbc -> {
      jdbc.update("INSERT INTO forgecore.fc_conversation_message(id, organization_id, session_id, role, content) VALUES (?, ?, ?, 'user', ?)",
          UUID.randomUUID(), org, conversationId, content);
      if ("新对话".equals(String.valueOf(session.get("title")))) {
        jdbc.update("UPDATE forgecore.fc_conversation_session SET title = ?, updated_at = now() WHERE organization_id = ? AND id = ?",
            firstLine(content, 44), org, conversationId);
      } else {
        jdbc.update("UPDATE forgecore.fc_conversation_session SET updated_at = now() WHERE organization_id = ? AND id = ?", org, conversationId);
      }
      return null;
    });
    Path workspace = workspaceFor(org, conversationId, stringValue(session.get("workspacePath")));
    String prompt = buildChatPrompt(org, projectId, conversationId);
    RunnerResult result = runCli(org, conversationId, projectId, userId, provider, model, MAIN_BOT_PROMPT, prompt, workspace);
    boolean failed = result.exitCode() != 0 || result.timedOut() || blank(result.summary());
    String reply = failed ? "Agent CLI 调用失败：" + firstNonBlank(result.stderr(), result.summary(), "未返回内容") : result.summary();
    Map<String,Object> activity = new LinkedHashMap<>();
    activity.put("provider", provider);
    activity.put("model", model);
    activity.put("sessionId", result.sessionId());
    activity.put("failed", failed);
    if (failed) activity.put("error", truncate(firstNonBlank(result.stderr(), result.summary(), "unknown error"), 4000));
    db.inTenant(org, jdbc -> {
      jdbc.update("INSERT INTO forgecore.fc_conversation_message(id, organization_id, session_id, role, content, activity, usage) VALUES (?, ?, ?, 'assistant', ?, ?::jsonb, ?::jsonb)",
          UUID.randomUUID(), org, conversationId, reply, write(activity), write(result.usage()));
      jdbc.update("UPDATE forgecore.fc_conversation_session SET cli_session_id = COALESCE(?, cli_session_id), workspace_path = ?, updated_at = now() WHERE organization_id = ? AND id = ?",
          blank(result.sessionId()) ? null : result.sessionId(), workspace.toString(), org, conversationId);
      return null;
    });
    return getConversation(org, conversationId);
  }

  public RequirementDetail createTask(UUID org, UUID userId, UUID conversationId, CreateTask request) {
    Map<String,Object> session = db.inTenant(org, jdbc -> session(jdbc, org, conversationId));
    UUID projectId = asUuid(session.get("projectId"));
    UUID existingId = db.inTenant(org, jdbc -> jdbc.query("SELECT id FROM forgecore.fc_requirement WHERE organization_id = ? AND conversation_session_id = ? AND deleted_at IS NULL ORDER BY created_at DESC LIMIT 1",
        (rs, row) -> rs.getObject(1, UUID.class), org, conversationId).stream().findFirst().orElse(null));
    if (existingId != null) return requirements.get(org, existingId);
    String provider = normalizeProvider(stringValue(session.get("executorKind")));
    String model = stringValue(session.get("modelCode"));
    String transcript = transcript(org, conversationId, 60);
    String extractPrompt = "项目：" + projectContext(org, projectId) + "\n\n对话记录：\n" + transcript + "\n\n请输出任务 JSON。";
    Path workspace = workspaceFor(org, conversationId, stringValue(session.get("workspacePath")));
    RunnerResult extracted = runCli(org, conversationId, projectId, userId, provider, model, TASK_EXTRACT_PROMPT, extractPrompt, workspace);
    Map<String,Object> parsed = extracted.exitCode() == 0 && !extracted.timedOut() ? parseJsonObject(extracted.summary()) : null;
    String fallbackTitle = request != null && !blank(request.title()) ? request.title().trim() : fallbackTaskTitle(org, conversationId, stringValue(session.get("title")));
    String title = parsed == null ? fallbackTitle : firstNonBlank(stringValue(parsed.get("title")), fallbackTitle);
    String requirementType = parsed == null ? "feature" : normalizeRequirementType(stringValue(parsed.get("requirementType")));
    String priority = parsed == null ? "medium" : normalizePriority(stringValue(parsed.get("priority")));
    String description = parsed == null ? transcript : firstNonBlank(stringValue(parsed.get("description")), transcript);
    List<Object> acceptanceCriteria = parsed == null ? List.of() : asList(parsed.get("acceptanceCriteria"));
    List<Object> userStories = parsed == null ? List.of() : asList(parsed.get("userStories"));
    String baseKey = parsed == null ? null : stringValue(parsed.get("requirementKey"));
    String key = uniqueRequirementKey(org, projectId, blank(baseKey) ? "TASK-" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE) + "-" + UUID.randomUUID().toString().substring(0, 4) : baseKey);
    Map<String,Object> rawInput = new LinkedHashMap<>();
    rawInput.put("description", description);
    rawInput.put("acceptanceCriteria", acceptanceCriteria);
    rawInput.put("userStories", userStories);
    rawInput.put("source", "conversation");
    rawInput.put("conversationId", conversationId.toString());
    rawInput.put("executorKind", provider);
    if (!blank(model)) rawInput.put("model", model);
    RequirementDetail created = requirements.create(org, userId, new RequirementService.CreateRequirement(projectId, key, title, requirementType, priority, rawInput));
    UUID createdId = created.requirement().id();
    db.inTenant(org, jdbc -> {
      jdbc.update("UPDATE forgecore.fc_requirement SET conversation_session_id = ? WHERE organization_id = ? AND id = ?", conversationId, org, createdId);
      Map<String,Object> activity = new LinkedHashMap<>();
      activity.put("requirementId", createdId.toString());
      activity.put("provider", provider);
      jdbc.update("INSERT INTO forgecore.fc_conversation_message(id, organization_id, session_id, role, content, activity) VALUES (?, ?, ?, 'assistant', ?, ?::jsonb)",
          UUID.randomUUID(), org, conversationId, "已根据对话创建任务「" + title + "」。", write(activity));
      jdbc.update("UPDATE forgecore.fc_conversation_session SET updated_at = now() WHERE organization_id = ? AND id = ?", org, conversationId);
      return null;
    });
    return requirements.get(org, createdId);
  }

  public Map<String,Object> runFromConversation(UUID org, UUID userId, UUID conversationId, StartRun request) {
    Map<String,Object> session = db.inTenant(org, jdbc -> session(jdbc, org, conversationId));
    UUID projectId = asUuid(session.get("projectId"));
    UUID existingId = db.inTenant(org, jdbc -> jdbc.query("SELECT id FROM forgecore.fc_requirement WHERE organization_id = ? AND conversation_session_id = ? AND deleted_at IS NULL ORDER BY created_at DESC LIMIT 1",
        (rs, row) -> rs.getObject(1, UUID.class), org, conversationId).stream().findFirst().orElse(null));
    UUID requirementId = existingId == null ? createTask(org, userId, conversationId, new CreateTask(null)).requirement().id() : existingId;
    RequirementDetail detail = requirements.get(org, requirementId);
    String prompt = lastUserMessage(org, conversationId);
    if (blank(prompt)) prompt = detail.requirement().title();
    Map<String,Object> input = new LinkedHashMap<>();
    if (detail.currentVersion() != null && detail.currentVersion().rawInput() != null) input.putAll(detail.currentVersion().rawInput());
    input.put("description", prompt);
    input.put("conversationId", conversationId.toString());
    input.put("requirementKey", detail.requirement().requirementKey());
    input.put("prompt", prompt);
    String displayName = request != null && !blank(request.displayName()) ? request.displayName().trim() : detail.requirement().title();
    Map<String,Object> created = runs.create(org, userId, new RunService.CreateRun(projectId, request == null ? null : request.workflowVersionId(), requirementId, displayName, input, request == null ? null : request.selectedRepositories()));
    UUID runId = asUuid(created.get("id"));
    db.inTenant(org, jdbc -> {
      jdbc.update("UPDATE forgecore.fc_requirement SET status = CASE WHEN status IN ('completed','cancelled','rejected') THEN status ELSE 'in_progress' END, updated_at = now() WHERE organization_id = ? AND id = ?", org, requirementId);
      Map<String,Object> activity = new LinkedHashMap<>();
      activity.put("runId", runId == null ? null : runId.toString());
      activity.put("workflowVersionId", request == null ? null : String.valueOf(request.workflowVersionId()));
      jdbc.update("INSERT INTO forgecore.fc_conversation_message(id, organization_id, session_id, role, content, activity) VALUES (?, ?, ?, 'assistant', ?, ?::jsonb)",
          UUID.randomUUID(), org, conversationId, "已启动运行「" + displayName + "」，可在运行中心查看节点和 Git 提交结果。", write(activity));
      jdbc.update("UPDATE forgecore.fc_conversation_session SET updated_at = now() WHERE organization_id = ? AND id = ?", org, conversationId);
      return null;
    });
    return created;
  }

  private RunnerResult runCli(UUID org, UUID sessionId, UUID projectId, UUID userId, String provider, String model, String systemPrompt, String prompt, Path workspace) {
    String secretRef = resolveSecretRef(org, projectId, userId, provider);
    RunnerTask task = new RunnerTask(sessionId, UUID.randomUUID(), provider, prompt, systemPrompt, workspace.toString(), model, null,
        "workspace-write", null, secretRef, List.of(), Map.of("timeoutSeconds", "600"));
    try {
      return launcher.launch(task, Duration.ofSeconds(600));
    } catch (RuntimeException ex) {
      return new RunnerResult(1, false, null, "", List.of(), Map.of(), ex.getMessage());
    }
  }

  private Path workspaceFor(UUID org, UUID conversationId, String saved) {
    Path root = Path.of(workspaceRoot).toAbsolutePath().normalize();
    Path path = !blank(saved) ? Path.of(saved).toAbsolutePath().normalize() : root.resolve(org.toString()).resolve("conversations").resolve(conversationId.toString()).resolve("workspace").normalize();
    try { Files.createDirectories(path); } catch (Exception ex) { throw new IllegalStateException("Cannot create conversation workspace", ex); }
    return path;
  }

  private String resolveSecretRef(UUID org, UUID projectId, UUID userId, String provider) {
    String cliKind = normalizeProvider(provider);
    return db.inTenant(org, jdbc -> jdbc.queryForList(
        "SELECT secret_ref FROM forgecore.fc_credential_binding WHERE organization_id = ? AND binding_type = 'agent_cli' AND (provider_kind = ? OR (? = 'deepseek-harness' AND provider_kind = 'dsh')) AND status = 'active' AND (expires_at IS NULL OR expires_at > now()) AND (project_id = ? OR project_id IS NULL) AND (user_id IS NULL OR user_id = ?) ORDER BY CASE WHEN provider_kind = ? THEN 0 WHEN user_id = ? THEN 1 WHEN project_id = ? THEN 2 ELSE 3 END LIMIT 1",
        String.class, org, cliKind, cliKind, projectId, userId, cliKind, userId, projectId).stream().findFirst().orElse(null));
  }

  private Map<String,Object> detail(JdbcTemplate jdbc, UUID org, UUID conversationId) {
    Map<String,Object> session = session(jdbc, org, conversationId);
    List<Map<String,Object>> messages = ApiMaps.camel(jdbc.queryForList(
        "SELECT id, role, content, activity::text AS activity, usage::text AS usage, created_at FROM forgecore.fc_conversation_message WHERE organization_id = ? AND session_id = ? ORDER BY created_at, id",
        org, conversationId));
    Map<String,Object> result = new LinkedHashMap<>();
    result.put("session", session);
    result.put("messages", messages);
    return result;
  }

  private Map<String,Object> session(JdbcTemplate jdbc, UUID org, UUID conversationId) {
    return ApiMaps.camel(jdbc.queryForList("SELECT s.id, s.project_id, s.user_id, s.title, s.executor_kind, s.model_code, s.cli_session_id, s.workspace_path, s.status, s.created_at, s.updated_at, (SELECT r.id FROM forgecore.fc_requirement r WHERE r.organization_id = s.organization_id AND r.conversation_session_id = s.id AND r.deleted_at IS NULL ORDER BY r.created_at DESC LIMIT 1) AS requirement_id FROM forgecore.fc_conversation_session s WHERE s.organization_id = ? AND s.id = ? AND s.status = 'active'", org, conversationId)
        .stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Conversation not found")));
  }

  private String buildChatPrompt(UUID org, UUID projectId, UUID conversationId) {
    return "项目上下文：" + projectContext(org, projectId) + "\n\n对话历史：\n" + transcript(org, conversationId, 40)
        + "\n请以 Main Bot 身份回复用户最后一条消息，给出清晰的下一步建议。如果需求已经足够明确，可以提醒用户点击“从对话创建任务”。";
  }

  private String projectContext(UUID org, UUID projectId) {
    return db.inTenant(org, jdbc -> {
      List<Map<String,Object>> projects = jdbc.queryForList("SELECT name, description, frontend_stack::text AS frontend_stack, backend_stack::text AS backend_stack, database_stack::text AS database_stack, development_rules FROM forgecore.fc_project WHERE organization_id = ? AND id = ?", org, projectId);
      if (projects.isEmpty()) return "项目不存在";
      Map<String,Object> project = projects.getFirst();
      List<Map<String,Object>> repos = jdbc.queryForList("SELECT r.provider, r.project_path, r.clone_url, r.default_branch, r.local_path FROM forgecore.fc_repository r JOIN forgecore.fc_project_repository pr ON pr.repository_id = r.id AND pr.organization_id = r.organization_id WHERE r.organization_id = ? AND pr.project_id = ? AND r.status = 'active'", org, projectId);
      return project.get("name") + " - " + project.getOrDefault("description", "")
          + "；frontend=" + project.get("frontend_stack") + "；backend=" + project.get("backend_stack")
          + "；repositories=" + (repos.isEmpty() ? "未绑定本地或 GitLab 仓库" : repos.stream().map(item -> item.get("provider") + ":" + (item.get("local_path") == null ? item.get("clone_url") : item.get("local_path"))).toList());
    });
  }

  private String transcript(UUID org, UUID conversationId, int limit) {
    return db.inTenant(org, jdbc -> {
      List<Map<String,Object>> rows = jdbc.queryForList("SELECT role, content FROM forgecore.fc_conversation_message WHERE organization_id = ? AND session_id = ? ORDER BY created_at DESC, id DESC LIMIT ?", org, conversationId, limit);
      List<String> lines = new ArrayList<>();
      for (int i = rows.size() - 1; i >= 0; i--) {
        Map<String,Object> row = rows.get(i);
        lines.add(String.valueOf(row.get("role")).toUpperCase(Locale.ROOT) + ": " + String.valueOf(row.get("content")));
      }
      return String.join("\n\n", lines);
    });
  }

  private String fallbackTaskTitle(UUID org, UUID conversationId, String sessionTitle) {
    if (!blank(sessionTitle) && !"新对话".equals(sessionTitle)) return sessionTitle;
    String message = lastUserMessage(org, conversationId);
    return blank(message) ? "对话创建的任务" : firstLine(message, 60);
  }

  private String lastUserMessage(UUID org, UUID conversationId) {
    return db.inTenant(org, jdbc -> jdbc.query("SELECT content FROM forgecore.fc_conversation_message WHERE organization_id = ? AND session_id = ? AND role = 'user' ORDER BY created_at DESC, id DESC LIMIT 1", (rs, row) -> rs.getString(1), org, conversationId).stream().findFirst().orElse(""));
  }

  private String uniqueRequirementKey(UUID org, UUID projectId, String base) {
    String sanitized = base == null ? "TASK" : base.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_-]", "-");
    if (sanitized.isBlank()) sanitized = "TASK";
    if (sanitized.length() > 60) sanitized = sanitized.substring(0, 60);
    String candidate = sanitized;
    int suffix = 1;
    while (true) {
      final String probe = candidate;
      boolean exists = Boolean.TRUE.equals(db.inTenant(org, jdbc -> jdbc.queryForObject(
          "SELECT EXISTS (SELECT 1 FROM forgecore.fc_requirement WHERE organization_id = ? AND project_id = ? AND requirement_key = ?)",
          Boolean.class, org, projectId, probe)));
      if (!exists) break;
      candidate = sanitized + "-" + suffix++;
    }
    return candidate;
  }

  private boolean hostCodexAuth() {
    if (!blank(System.getenv("CODEX_API_KEY")) || !blank(System.getenv("OPENAI_API_KEY"))) return true;
    Path hostHome = Path.of(firstNonBlank(System.getenv("CODEX_HOME"), Path.of(System.getProperty("user.home"), ".codex").toString()));
    return Files.exists(hostHome.resolve("auth.json"));
  }

  private Map<String,Object> parseJsonObject(String value) {
    if (blank(value)) return null;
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
    try {
      JsonNode node = json.readTree(candidate.substring(start, end + 1));
      if (node == null || !node.isObject()) return null;
      return json.convertValue(node, MAP);
    } catch (Exception ex) {
      return null;
    }
  }

  private static String normalizeProvider(String value) {
    if (blank(value)) return "codex";
    String normalized = value.trim().toLowerCase(Locale.ROOT);
    if ("dsh".equals(normalized) || "deepseek".equals(normalized) || "deepseek_harness".equals(normalized)) return "deepseek-harness";
    return "codex".equals(normalized) ? "codex" : normalized;
  }
  private static String normalizeRequirementType(String value) {
    String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    return List.of("feature","product","bug","tech_debt","change").contains(normalized) ? normalized : "feature";
  }
  private static String normalizePriority(String value) {
    String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    return List.of("critical","high","medium","low").contains(normalized) ? normalized : "medium";
  }
  private static List<Object> asList(Object value) { return value instanceof List<?> list ? new ArrayList<>(list) : List.of(); }
  private static UUID asUuid(Object value) {
    if (value instanceof UUID id) return id;
    try { return value == null ? null : UUID.fromString(String.valueOf(value)); }
    catch (Exception ex) { return null; }
  }
  private static String stringValue(Object value) { return value == null ? null : String.valueOf(value); }
  private static boolean blank(String value) { return value == null || value.isBlank(); }
  private static String firstNonBlank(String... values) {
    for (String value : values) if (!blank(value)) return value;
    return null;
  }
  private static String firstLine(String value, int limit) {
    if (value == null) return "";
    String line = value.lines().findFirst().orElse("").trim();
    return line.length() <= limit ? line : line.substring(0, limit);
  }
  private static String truncate(String value, int limit) {
    if (value == null) return "";
    return value.length() <= limit ? value : value.substring(0, limit);
  }
  private String write(Object value) {
    try { return json.writeValueAsString(value == null ? Map.of() : value); }
    catch (Exception ex) { throw new IllegalArgumentException(ex); }
  }

  public record CapabilityView(String id, String name, boolean available, String version, String message, boolean credentialAvailable, String engine) {}
  public record CliModelCatalogView(String cliKind, String defaultModel, List<ModelOptionView> models, String source) {}
  public record ModelOptionView(String modelCode, String displayName, String description) {}
  private record CodexCatalogInfo(String defaultModel, List<ModelOptionView> models, String source) {}
  public record CreateConversation(UUID projectId, String title, String executorKind, String modelCode) {}
  public record UpdateConversation(String title, String executorKind, String modelCode) {}
  public record SendMessage(String content) {}
  public record CreateTask(String title) {}
  public record StartRun(UUID workflowVersionId, String displayName, List<UUID> selectedRepositories) {}
}

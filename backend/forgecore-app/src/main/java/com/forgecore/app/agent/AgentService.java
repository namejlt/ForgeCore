package com.forgecore.app.agent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.common.ApiMaps;
import com.forgecore.app.persistence.TenantDatabase;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class AgentService {
  private final TenantDatabase db; private final ObjectMapper json;
  public AgentService(TenantDatabase db, ObjectMapper json) { this.db = db; this.json = json; }
  public List<Map<String,Object>> list(UUID org) { return listVisible(org, null, true); }
  public List<Map<String,Object>> listVisible(UUID org, UUID userId, boolean admin) {
    return db.inTenant(org, jdbc -> ApiMaps.camel(jdbc.queryForList("SELECT a.id, a.agent_code, a.name, a.role_type, a.description, a.status, a.project_id, a.created_at FROM forgecore.fc_agent_definition a WHERE a.organization_id = ? AND (? OR a.project_id IS NULL OR EXISTS (SELECT 1 FROM forgecore.fc_project_member m WHERE m.organization_id = a.organization_id AND m.project_id = a.project_id AND m.user_id = ?)) ORDER BY a.created_at DESC", org, admin, userId)));
  }
  public Map<String,Object> create(UUID org, UUID user, AgentRequest request) {
    validateRequired(request);
    return db.inTenant(org, jdbc -> {
      if (request.projectId() != null) requireProject(jdbc, org, request.projectId());
      UUID id = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_agent_definition(id, organization_id, project_id, agent_code, name, role_type, description, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 'active', ?)", id, org, request.projectId(), request.agentCode(), request.name(), request.roleType(), request.description(), user);
      audit(jdbc, org, request.projectId(), user, "agent.created", "agent_definition", id);
      return ApiMaps.camel(find(jdbc, org, id));
    });
  }
  public List<Map<String,Object>> versions(UUID org, UUID agentId) { return db.inTenant(org, jdbc -> ApiMaps.camel(jdbc.queryForList("SELECT id, version_no, executor_type, model_config_id, status, checksum, created_at FROM forgecore.fc_agent_version WHERE organization_id = ? AND agent_id = ? ORDER BY version_no DESC", org, agentId))); }
  public Map<String,Object> createVersion(UUID org, UUID user, UUID agentId, VersionRequest request) {
    if (request == null || (request.executorType() != null && !Set.of("cli","api").contains(request.executorType()))) throw new IllegalArgumentException("executorType must be cli or api");
    return db.inTenant(org, jdbc -> {
      Map<String,Object> agent = find(jdbc, org, agentId);
      String executorType = request.executorType() == null ? "cli" : request.executorType();
      Map<String,Object> config = request.executionConfig() == null ? Map.of() : request.executionConfig();
 if ("cli".equals(executorType) && !Set.of("codex","deepseek-harness","dsh").contains(String.valueOf(config.getOrDefault("cliKind", "")))) throw new IllegalArgumentException("executionConfig.cliKind must be codex or deepseek-harness");
 String sandbox = String.valueOf(config.getOrDefault("sandboxMode", config.getOrDefault("codexSandboxMode", "workspace-write"))); if (!Set.of("read-only","workspace-write").contains(sandbox)) throw new IllegalArgumentException("Unsafe sandboxMode");
      Set<String> allowedTools = Set.of("git","file","shell","http","browser","database_readonly","mcp","ci","test","artifact"); if (request.toolAllowlist() != null) for (String tool : request.toolAllowlist()) if (!allowedTools.contains(tool)) throw new IllegalArgumentException("Unsupported tool allowlist entry: " + tool);
      if (request.modelConfigId() != null) {
        Integer modelCount = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_model_config WHERE organization_id = ? AND id = ?", Integer.class, org, request.modelConfigId());
        if (modelCount == null || modelCount == 0) throw new IllegalArgumentException("Model config not found");
      }
      int version = jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM forgecore.fc_agent_version WHERE organization_id = ? AND agent_id = ?", Integer.class, org, agentId);
      String configText = write(config); String inputJson = jsonValue(request.inputSchema(), Map.of()); String outputJson = jsonValue(request.outputSchema(), Map.of()); String toolsJson = jsonValue(request.toolAllowlist(), List.of()); String knowledgeJson = jsonValue(request.knowledgeScope(), Map.of()); String budgetJson = jsonValue(request.budgetConfig(), Map.of()); UUID id = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_agent_version(id, organization_id, agent_id, version_no, executor_type, model_config_id, system_prompt, input_schema, output_schema, tool_allowlist, knowledge_scope, execution_config, budget_config, checksum, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb, ?, 'draft', ?)", id, org, agentId, version, executorType, request.modelConfigId(), request.systemPrompt() == null ? "" : request.systemPrompt(), inputJson, outputJson, toolsJson, knowledgeJson, configText, budgetJson, checksum(configText + "|" + String.valueOf(request.systemPrompt()) + "|" + inputJson + "|" + outputJson + "|" + toolsJson), user);
      audit(jdbc, org, asUuid(agent.get("project_id")), user, "agent.version.created", "agent_version", id);
      return ApiMaps.camel(findVersion(jdbc, org, id));
    });
  }
  public Map<String,Object> publishVersion(UUID org, UUID user, UUID agentId, UUID versionId) {
    return db.inTenant(org, jdbc -> {
      int updated = jdbc.update("UPDATE forgecore.fc_agent_version SET status = 'published' WHERE organization_id = ? AND id = ? AND agent_id = ? AND status = 'draft'", org, versionId, agentId);
      if (updated == 0) throw new IllegalArgumentException("Agent version is not a draft for this agent");
      UUID projectId = jdbc.query("SELECT a.project_id FROM forgecore.fc_agent_version v JOIN forgecore.fc_agent_definition a ON a.id = v.agent_id AND a.organization_id = v.organization_id WHERE v.organization_id = ? AND v.id = ?", (rs, row) -> rs.getObject(1, UUID.class), org, versionId).stream().findFirst().orElse(null);
      jdbc.update("INSERT INTO forgecore.fc_outbox_event(id, organization_id, aggregate_type, aggregate_id, event_type, payload) VALUES (?, ?, 'agent_version', ?, 'AgentVersionPublished', ?::jsonb)", UUID.randomUUID(), org, versionId, write(Map.of("agentVersionId", versionId.toString(), "publishedBy", user.toString())));
      audit(jdbc, org, projectId, user, "agent.version.published", "agent_version", versionId);
      return ApiMaps.camel(findVersion(jdbc, org, versionId));
    });
  }
  private void validateRequired(AgentRequest request) {
    if (request == null || blank(request.agentCode()) || blank(request.name()) || blank(request.roleType())) throw new IllegalArgumentException("agentCode, name and roleType are required");
  }
  private void requireProject(JdbcTemplate jdbc, UUID org, UUID projectId) {
    Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, projectId);
    if (count == null || count == 0) throw new IllegalArgumentException("Project not found");
  }
  private Map<String,Object> find(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.queryForList("SELECT id, agent_code, name, role_type, description, status, project_id, created_at FROM forgecore.fc_agent_definition WHERE organization_id = ? AND id = ?", org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Agent not found")); }
  private Map<String,Object> findVersion(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.queryForList("SELECT id, version_no, executor_type, model_config_id, status, checksum, created_at FROM forgecore.fc_agent_version WHERE organization_id = ? AND id = ?", org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Agent version not found")); }
  private static UUID asUuid(Object value) { return value instanceof UUID id ? id : null; }
  private static boolean blank(String value) { return value == null || value.isBlank(); }
  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID actor, String action, String type, UUID id) { jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, ?, 'user', ?, ?, ?, ?, '{}'::jsonb)", org, project, actor, action, type, id); }
  private String write(Object value) { try { return json.writeValueAsString(value == null ? Map.of() : value); } catch (Exception ex) { throw new IllegalArgumentException("Invalid JSON payload", ex); } }
  private String jsonValue(Object value, Object fallback) { try { return json.writeValueAsString(value == null ? fallback : value); } catch (Exception ex) { throw new IllegalArgumentException("Invalid JSON payload", ex); } }
  private static String checksum(String value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); } catch (Exception ex) { throw new IllegalStateException(ex); } }
  public record AgentRequest(UUID projectId, String agentCode, String name, String roleType, String description) {}
  public record VersionRequest(String executorType, UUID modelConfigId, String systemPrompt, Map<String,Object> inputSchema, Map<String,Object> outputSchema, List<String> toolAllowlist, Map<String,Object> knowledgeScope, Map<String,Object> executionConfig, Map<String,Object> budgetConfig) {}
}

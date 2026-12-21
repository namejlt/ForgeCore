package com.forgecore.app.agent;
import com.fasterxml.jackson.databind.ObjectMapper;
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
  public List<Map<String,Object>> list(UUID org) { return db.inTenant(org, jdbc -> jdbc.queryForList("SELECT id, agent_code, name, role_type, description, status, created_at FROM forgecore.fc_agent_definition WHERE organization_id = ? ORDER BY created_at DESC", org)); }
  public Map<String,Object> create(UUID org, UUID user, AgentRequest request) { UUID id = UUID.randomUUID(); return db.inTenant(org, jdbc -> { jdbc.update("INSERT INTO forgecore.fc_agent_definition(id, organization_id, project_id, agent_code, name, role_type, description, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 'active', ?)", id, org, request.projectId(), request.agentCode(), request.name(), request.roleType(), request.description(), user); return find(jdbc, org, id); }); }
  public List<Map<String,Object>> versions(UUID org, UUID agentId) { return db.inTenant(org, jdbc -> jdbc.queryForList("SELECT id, version_no, executor_type, executor_name, model_config_id, status, checksum, created_at FROM forgecore.fc_agent_version WHERE organization_id = ? AND agent_id = ? ORDER BY version_no DESC", org, agentId)); }
  public Map<String,Object> createVersion(UUID org, UUID user, UUID agentId, VersionRequest request) { return db.inTenant(org, jdbc -> {
    int version = jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM forgecore.fc_agent_version WHERE organization_id = ? AND agent_id = ?", Integer.class, org, agentId);
    String cliKind = request.executorType().equals("cli") ? String.valueOf(request.executionConfig().getOrDefault("cliKind", "")) : null;
    if (request.executorType().equals("cli") && !"codex".equals(cliKind)) throw new IllegalArgumentException("Only Codex CLI is certified in P0; set executionConfig.cliKind=codex");
    String config = write(request.executionConfig()); UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO forgecore.fc_agent_version(id, organization_id, agent_id, version_no, executor_type, model_config_id, system_prompt, input_schema, output_schema, tool_allowlist, knowledge_scope, execution_config, budget_config, checksum, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb, ?, 'draft', ?)", id, org, agentId, version, request.executorType(), request.modelConfigId(), request.systemPrompt(), write(request.inputSchema()), write(request.outputSchema()), write(request.toolAllowlist()), write(request.knowledgeScope()), config, write(request.budgetConfig()), checksum(config), user);
    return findVersion(jdbc, org, id);
  }); }
  private Map<String,Object> find(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.queryForList("SELECT id, agent_code, name, role_type, description, status, created_at FROM forgecore.fc_agent_definition WHERE organization_id = ? AND id = ?", org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Agent not found")); }
  private Map<String,Object> findVersion(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.queryForList("SELECT id, version_no, executor_type, executor_name, model_config_id, status, checksum, created_at FROM forgecore.fc_agent_version WHERE organization_id = ? AND id = ?", org, id).stream().findFirst().orElseThrow(); }
  private String write(Object value) { try { return json.writeValueAsString(value == null ? Map.of() : value); } catch (Exception ex) { throw new IllegalArgumentException("Invalid JSON payload", ex); } }
  private static String checksum(String value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); } catch (Exception ex) { throw new IllegalStateException(ex); } }
  public record AgentRequest(UUID projectId, String agentCode, String name, String roleType, String description) {}
  public record VersionRequest(String executorType, UUID modelConfigId, String systemPrompt, Map<String,Object> inputSchema, Map<String,Object> outputSchema, List<String> toolAllowlist, Map<String,Object> knowledgeScope, Map<String,Object> executionConfig, Map<String,Object> budgetConfig) {}
}

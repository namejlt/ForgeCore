package com.forgecore.app.catalog;
import com.forgecore.app.persistence.TenantDatabase;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class ToolGatewayService {
  private final TenantDatabase db; public ToolGatewayService(TenantDatabase db) { this.db = db; }
  public ToolAuthorization authorize(UUID org, UUID user, UUID projectId, UUID agentVersionId, String toolCode, String action) {
    if (projectId == null || toolCode == null || toolCode.isBlank() || action == null || action.isBlank()) throw new IllegalArgumentException("projectId, toolCode and action are required");
    return db.inTenant(org, jdbc -> {
      Integer project = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, projectId); if (project == null || project == 0) throw new IllegalArgumentException("Project not found");
      List<Map<String,Object>> definitions = jdbc.queryForList("SELECT id, status FROM forgecore.fc_tool_definition WHERE organization_id = ? AND tool_code = ? AND status = 'active'", org, toolCode);
      String reason = definitions.isEmpty() ? "TOOL_NOT_DEFINED" : null;
      if (reason == null && agentVersionId != null) { List<Boolean> allowed = jdbc.query("SELECT tool_allowlist @> to_jsonb(?::text) AS allowed FROM forgecore.fc_agent_version WHERE organization_id = ? AND id = ?", (rs, row) -> rs.getBoolean(1), toolCode, org, agentVersionId); if (allowed.isEmpty()) reason = "AGENT_VERSION_NOT_FOUND"; else if (!allowed.getFirst()) reason = "TOOL_NOT_IN_ALLOWLIST"; }
      boolean permitted = reason == null;
      jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, ?, 'user', ?, 'tool.authorization_checked', 'tool', ?, ?::jsonb)", org, projectId, user, toolCode, write(Map.of("toolCode", toolCode, "operation", action, "agentVersionId", agentVersionId == null ? "" : agentVersionId.toString(), "allowed", permitted, "reason", reason == null ? "" : reason)));
      return new ToolAuthorization(permitted, toolCode, action, reason == null ? "AUTHORIZED" : reason);
    });
  }
  private String write(Object value) { try { return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(value); } catch (Exception ex) { return "{}"; } }
  public record ToolAuthorization(boolean allowed, String toolCode, String action, String reason) {}
}

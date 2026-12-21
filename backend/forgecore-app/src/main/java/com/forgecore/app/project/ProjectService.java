package com.forgecore.app.project;
import com.forgecore.app.common.ApiMaps;
import com.forgecore.app.persistence.TenantDatabase;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class ProjectService {
  private static final String PROJECT_COLUMNS = "id, project_key, name, description, status, default_branch, frontend_stack, backend_stack, database_stack, build_config, development_rules, settings, created_by, created_at, updated_at";
  private final TenantDatabase db;
  public ProjectService(TenantDatabase db) { this.db = db; }
  public List<Map<String,Object>> list(UUID org) { return listVisible(org, null, true, null); }
  public List<Map<String,Object>> listVisible(UUID org, UUID userId, boolean admin) { return listVisible(org, userId, admin, null); }
  public List<Map<String,Object>> listVisible(UUID org, UUID userId, boolean admin, String status) {
    return db.inTenant(org, jdbc -> {
      StringBuilder sql = new StringBuilder("SELECT " + PROJECT_COLUMNS + " FROM forgecore.fc_project p WHERE p.organization_id = ? AND p.deleted_at IS NULL"); List<Object> args = new ArrayList<>(); args.add(org);
      if (status != null && !status.isBlank()) { sql.append(" AND p.status = ?"); args.add(status); }
      if (!admin) { sql.append(" AND EXISTS (SELECT 1 FROM forgecore.fc_project_member m WHERE m.organization_id = p.organization_id AND m.project_id = p.id AND m.user_id = ?)"); args.add(userId); }
      sql.append(" ORDER BY p.created_at DESC");
      return responseList(jdbc.queryForList(sql.toString(), args.toArray()));
    });
  }
  public Map<String,Object> get(UUID org, UUID id) { return db.inTenant(org, jdbc -> response(one(jdbc, "SELECT id, project_key, name, description, status, default_branch, frontend_stack, backend_stack, database_stack, build_config, development_rules, settings, created_by, created_at, updated_at FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", org, id))); }
  public Map<String,Object> create(UUID org, UUID user, ProjectRequest request) {
    if (request == null || blank(request.projectKey()) || blank(request.name())) throw new IllegalArgumentException("projectKey and name are required");
    UUID id = UUID.randomUUID();
    return db.inTenant(org, jdbc -> {
      jdbc.update("INSERT INTO forgecore.fc_project(id, organization_id, project_key, name, description, status, default_branch, created_by) VALUES (?, ?, ?, ?, ?, 'active', ?, ?)", id, org, request.projectKey(), request.name(), request.description(), blank(request.defaultBranch()) ? "main" : request.defaultBranch(), user);
      if (user != null) jdbc.update("INSERT INTO forgecore.fc_project_member(organization_id, project_id, user_id, member_role) VALUES (?, ?, ?, 'owner') ON CONFLICT (project_id, user_id) DO NOTHING", org, id, user);
      String[][] defaults = {{"build-success","Build must succeed","build","blocker"},{"unit-tests","Unit and integration tests must pass","test","blocker"},{"api-contract","OpenAPI backward compatibility","api_contract","critical"},{"security-scan","No unwaived critical security findings","security","blocker"},{"migration-check","Database migrations must be verifiable","database","blocker"},{"e2e-smoke","Core end-to-end flow must pass","test","critical"}}; for (String[] rule : defaults) jdbc.update("INSERT INTO forgecore.fc_quality_rule(id, organization_id, project_id, rule_code, name, category, severity, is_blocking, enabled) VALUES (?, ?, ?, ?, ?, ?, ?, true, true) ON CONFLICT DO NOTHING", UUID.randomUUID(), org, id, rule[0], rule[1], rule[2], rule[3]);
      audit(jdbc, org, id, user, "project.created", Map.of("projectKey", request.projectKey()));
      return response(one(jdbc, "SELECT id, project_key, name, description, status, default_branch, frontend_stack, backend_stack, database_stack, build_config, development_rules, settings, created_by, created_at, updated_at FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", org, id));
    });
  }
  public Map<String,Object> update(UUID org, UUID user, UUID id, UpdateProject request) {
    if (request == null) throw new IllegalArgumentException("request is required");
    if (request.status() != null && !Set.of("active","paused","archived").contains(request.status())) throw new IllegalArgumentException("Unsupported project status");
    return db.inTenant(org, jdbc -> {
      int updated = jdbc.update("UPDATE forgecore.fc_project SET name = COALESCE(?, name), description = COALESCE(?, description), status = COALESCE(?, status), default_branch = COALESCE(?, default_branch), frontend_stack = COALESCE(?::jsonb, frontend_stack), backend_stack = COALESCE(?::jsonb, backend_stack), database_stack = COALESCE(?::jsonb, database_stack), build_config = COALESCE(?::jsonb, build_config), development_rules = COALESCE(?, development_rules), settings = COALESCE(?::jsonb, settings), updated_at = now() WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", request.name(), request.description(), request.status(), request.defaultBranch(), jsonValue(request.frontendStack()), jsonValue(request.backendStack()), jsonValue(request.databaseStack()), jsonValue(request.buildConfig()), request.developmentRules(), jsonValue(request.settings()), org, id);
      if (updated == 0) throw new IllegalArgumentException("Project not found");
      audit(jdbc, org, id, user, "project.updated", Map.of("status", request.status() == null ? "" : request.status()));
      return response(one(jdbc, "SELECT id, project_key, name, description, status, default_branch, frontend_stack, backend_stack, database_stack, build_config, development_rules, settings, created_by, created_at, updated_at FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", org, id));
    });
  }
  public Map<String,Object> setStatus(UUID org, UUID user, UUID id, String status) { return update(org, user, id, new UpdateProject(null, null, status, null, null, null, null, null, null, null)); }
  private List<Map<String,Object>> responseList(List<Map<String,Object>> rows) { return rows.stream().map(this::response).toList(); }
  private Map<String,Object> response(Map<String,Object> row) { Map<String,Object> result = ApiMaps.camel(row); for (String key : List.of("frontendStack","backendStack","databaseStack","buildConfig","settings")) { Object value = result.get(key); if (value != null && !(value instanceof Map<?,?>)) { try { result.put(key, new com.fasterxml.jackson.databind.ObjectMapper().readValue(String.valueOf(value), Map.class)); } catch (Exception ignored) { result.put(key, Map.of()); } } } return result; }
  private Map<String,Object> one(JdbcTemplate jdbc, String sql, Object... args) { return jdbc.queryForList(sql, args).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Project not found")); }
  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID actor, String action, Map<String,Object> metadata) { jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, ?, 'user', ?, ?, 'project', ?, ?::jsonb)", org, project, actor, action, project, jsonValue(metadata)); }
  private static String jsonValue(Object value) { if (value == null) return null; try { return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  private static boolean blank(String value) { return value == null || value.isBlank(); }
  public record ProjectRequest(String projectKey, String name, String description, String defaultBranch) {}
  public record UpdateProject(String name, String description, String status, String defaultBranch, Map<String,Object> frontendStack, Map<String,Object> backendStack, Map<String,Object> databaseStack, Map<String,Object> buildConfig, String developmentRules, Map<String,Object> settings) {}
}

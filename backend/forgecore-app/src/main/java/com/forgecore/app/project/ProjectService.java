package com.forgecore.app.project;
import com.forgecore.app.common.ApiMaps;
import com.forgecore.app.persistence.TenantDatabase;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class ProjectService {
  private final TenantDatabase db;
  public ProjectService(TenantDatabase db) { this.db = db; }
  public List<Map<String,Object>> list(UUID org) { return db.inTenant(org, jdbc -> ApiMaps.camel(jdbc.queryForList("SELECT id, project_key, name, description, status, default_branch, created_at, updated_at FROM forgecore.fc_project WHERE organization_id = ? AND deleted_at IS NULL ORDER BY created_at DESC", org))); }
  public List<Map<String,Object>> listVisible(UUID org, UUID userId, boolean admin) { return db.inTenant(org, jdbc -> admin ? ApiMaps.camel(jdbc.queryForList("SELECT id, project_key, name, description, status, default_branch, created_at, updated_at FROM forgecore.fc_project WHERE organization_id = ? AND deleted_at IS NULL ORDER BY created_at DESC", org)) : ApiMaps.camel(jdbc.queryForList("SELECT p.id, p.project_key, p.name, p.description, p.status, p.default_branch, p.created_at, p.updated_at FROM forgecore.fc_project p WHERE p.organization_id = ? AND p.deleted_at IS NULL AND EXISTS (SELECT 1 FROM forgecore.fc_project_member m WHERE m.organization_id = p.organization_id AND m.project_id = p.id AND m.user_id = ?) ORDER BY p.created_at DESC", org, userId))); }
  public Map<String,Object> get(UUID org, UUID id) { return db.inTenant(org, jdbc -> ApiMaps.camel(one(jdbc, "SELECT id, project_key, name, description, status, default_branch, created_at, updated_at FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", org, id))); }
  public Map<String,Object> create(UUID org, UUID user, ProjectRequest request) {
    UUID id = UUID.randomUUID();
    return db.inTenant(org, jdbc -> {
      jdbc.update("INSERT INTO forgecore.fc_project(id, organization_id, project_key, name, description, status, default_branch, created_by) VALUES (?, ?, ?, ?, ?, 'active', ?, ?)", id, org, request.projectKey(), request.name(), request.description(), request.defaultBranch() == null ? "main" : request.defaultBranch(), user);
      if (user != null) {
        jdbc.update("INSERT INTO forgecore.fc_project_member(organization_id, project_id, user_id, member_role) VALUES (?, ?, ?, 'owner') ON CONFLICT (project_id, user_id) DO NOTHING", org, id, user);
      }
      return ApiMaps.camel(one(jdbc, "SELECT id, project_key, name, description, status, default_branch, created_at, updated_at FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", org, id));
    });
  }
  private Map<String,Object> one(JdbcTemplate jdbc, String sql, Object... args) { return jdbc.queryForList(sql, args).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Project not found")); }
  public record ProjectRequest(String projectKey, String name, String description, String defaultBranch) {}
}

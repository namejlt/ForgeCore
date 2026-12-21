package com.forgecore.app.identity;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.common.ApiMaps;
import com.forgecore.app.persistence.TenantDatabase;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
@Service
public class IdentityService {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private static final Set<String> MEMBER_ROLES = Set.of("owner","manager","product","developer","tester","operator","viewer");
  private final TenantDatabase db; private final PasswordEncoder passwords; private final ObjectMapper json;
  public IdentityService(TenantDatabase db, PasswordEncoder passwords, ObjectMapper json) { this.db = db; this.passwords = passwords; this.json = json; }
  public List<UserView> users(UUID org) { return db.inTenant(org, jdbc -> jdbc.query("SELECT u.id, u.organization_id, u.username, u.display_name, u.email, u.status, COALESCE(array_agg(DISTINCT r.role_code) FILTER (WHERE r.role_code IS NOT NULL), '{}') AS roles FROM forgecore.fc_user u LEFT JOIN forgecore.fc_user_role ur ON ur.user_id = u.id AND ur.organization_id = u.organization_id LEFT JOIN forgecore.fc_role r ON r.id = ur.role_id AND r.organization_id = u.organization_id WHERE u.organization_id = ? GROUP BY u.id ORDER BY u.created_at", (rs, row) -> new UserView(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class), rs.getString("username"), rs.getString("display_name"), rs.getString("email"), rs.getString("status"), strings(rs.getArray("roles"))), org)); }
  public UserView createUser(UUID org, UUID actor, CreateUser request) {
    if (request == null || blank(request.username()) || blank(request.displayName()) || blank(request.password())) throw new IllegalArgumentException("username, displayName and password are required");
    if (request.password().length() < 8) throw new IllegalArgumentException("password must be at least 8 characters");
    return db.inTenant(org, jdbc -> {
      UUID id = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_user(id, organization_id, username, display_name, email, status) VALUES (?, ?, ?, ?, ?, 'active')", id, org, request.username(), request.displayName(), blank(request.email()) ? null : request.email());
      jdbc.update("INSERT INTO forgecore.fc_local_credential(user_id, organization_id, password_hash, must_change_password) VALUES (?, ?, ?, ?)", id, org, passwords.encode(request.password()), request.mustChangePassword() == null || request.mustChangePassword());
      if (request.roleCodes() != null) for (String code : request.roleCodes()) assignRoleInternal(jdbc, org, actor, id, code);
      audit(jdbc, org, actor, "user.created", "user", id);
      return user(jdbc, org, id);
    });
  }
  public List<RoleView> roles(UUID org) { return db.inTenant(org, jdbc -> jdbc.query("SELECT r.id, r.role_code, r.name, r.description, r.is_system, COALESCE(array_agg(p.permission_code) FILTER (WHERE p.permission_code IS NOT NULL), '{}') AS permissions FROM forgecore.fc_role r LEFT JOIN forgecore.fc_role_permission rp ON rp.role_id = r.id AND rp.organization_id = r.organization_id LEFT JOIN forgecore.fc_permission p ON p.id = rp.permission_id WHERE r.organization_id = ? GROUP BY r.id ORDER BY r.role_code", (rs, row) -> new RoleView(rs.getObject("id", UUID.class), rs.getString("role_code"), rs.getString("name"), rs.getString("description"), rs.getBoolean("is_system"), strings(rs.getArray("permissions"))), org)); }
  public RoleView createRole(UUID org, UUID actor, CreateRole request) {
    if (request == null || blank(request.roleCode()) || blank(request.name())) throw new IllegalArgumentException("roleCode and name are required");
    return db.inTenant(org, jdbc -> {
      UUID id = UUID.randomUUID(); String code = request.roleCode().toUpperCase(Locale.ROOT);
      jdbc.update("INSERT INTO forgecore.fc_role(id, organization_id, role_code, name, description, is_system) VALUES (?, ?, ?, ?, ?, false)", id, org, code, request.name(), request.description());
      if (request.permissions() != null) for (String permission : request.permissions()) {
        List<UUID> ids = jdbc.query("SELECT id FROM forgecore.fc_permission WHERE permission_code = ?", (rs, row) -> rs.getObject(1, UUID.class), permission);
        if (ids.isEmpty()) throw new IllegalArgumentException("Unknown permission: " + permission);
        jdbc.update("INSERT INTO forgecore.fc_role_permission(organization_id, role_id, permission_id) VALUES (?, ?, ?) ON CONFLICT DO NOTHING", org, id, ids.getFirst());
      }
      audit(jdbc, org, actor, "role.created", "role", id);
      return jdbc.query("SELECT r.id, r.role_code, r.name, r.description, r.is_system, COALESCE(array_agg(p.permission_code) FILTER (WHERE p.permission_code IS NOT NULL), '{}') AS permissions FROM forgecore.fc_role r LEFT JOIN forgecore.fc_role_permission rp ON rp.role_id = r.id AND rp.organization_id = r.organization_id LEFT JOIN forgecore.fc_permission p ON p.id = rp.permission_id WHERE r.organization_id = ? AND r.id = ? GROUP BY r.id", (rs, row) -> role(rs), org, id).getFirst();
    });
  }
  public List<Map<String,Object>> permissions() { return ApiMaps.camel(db.jdbc().queryForList("SELECT permission_code, resource, action, description FROM forgecore.fc_permission ORDER BY permission_code")); }
  public void assignRole(UUID org, UUID actor, UUID userId, String roleCode) { db.inTenant(org, jdbc -> { assignRoleInternal(jdbc, org, actor, userId, roleCode); audit(jdbc, org, actor, "user.role_assigned", "user", userId); return null; }); }
  public List<MemberView> projectMembers(UUID org, UUID projectId) { return db.inTenant(org, jdbc -> jdbc.query("SELECT pm.project_id, pm.user_id, u.username, u.display_name, pm.member_role, pm.joined_at FROM forgecore.fc_project_member pm JOIN forgecore.fc_user u ON u.id = pm.user_id AND u.organization_id = pm.organization_id WHERE pm.organization_id = ? AND pm.project_id = ? ORDER BY pm.joined_at", (rs, row) -> new MemberView(rs.getObject("project_id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("username"), rs.getString("display_name"), rs.getString("member_role"), rs.getTimestamp("joined_at").toInstant()), org, projectId)); }
  public MemberView addProjectMember(UUID org, UUID actor, UUID projectId, AddMember request) {
    if (request == null || request.userId() == null || blank(request.memberRole())) throw new IllegalArgumentException("userId and memberRole are required");
    String role = request.memberRole().toLowerCase(Locale.ROOT); if (!MEMBER_ROLES.contains(role)) throw new IllegalArgumentException("Unsupported project member role");
    return db.inTenant(org, jdbc -> {
      Integer projectCount = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, projectId);
      if (projectCount == null || projectCount == 0) throw new IllegalArgumentException("Project not found");
      Integer userCount = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_user WHERE organization_id = ? AND id = ? AND status = 'active'", Integer.class, org, request.userId());
      if (userCount == null || userCount == 0) throw new IllegalArgumentException("User not found");
      jdbc.update("INSERT INTO forgecore.fc_project_member(organization_id, project_id, user_id, member_role) VALUES (?, ?, ?, ?) ON CONFLICT (project_id, user_id) DO UPDATE SET member_role = EXCLUDED.member_role", org, projectId, request.userId(), role);
      audit(jdbc, org, actor, "project.member.upserted", "project", projectId);
      return projectMembers(org, projectId).stream().filter(m -> m.userId().equals(request.userId())).findFirst().orElseThrow();
    });
  }
  private void assignRoleInternal(JdbcTemplate jdbc, UUID org, UUID actor, UUID userId, String roleCode) {
    if (blank(roleCode)) throw new IllegalArgumentException("roleCode is required");
    Integer userCount = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_user WHERE organization_id = ? AND id = ?", Integer.class, org, userId);
    if (userCount == null || userCount == 0) throw new IllegalArgumentException("User not found");
    List<UUID> roleIds = jdbc.query("SELECT id FROM forgecore.fc_role WHERE organization_id = ? AND role_code = ?", (rs, row) -> rs.getObject(1, UUID.class), org, roleCode.toUpperCase(Locale.ROOT));
    if (roleIds.isEmpty()) throw new IllegalArgumentException("Role not found");
    jdbc.update("INSERT INTO forgecore.fc_user_role(id, organization_id, user_id, role_id, granted_by) VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING", UUID.randomUUID(), org, userId, roleIds.getFirst(), actor);
  }
  private UserView user(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.query("SELECT u.id, u.organization_id, u.username, u.display_name, u.email, u.status, COALESCE(array_agg(DISTINCT r.role_code) FILTER (WHERE r.role_code IS NOT NULL), '{}') AS roles FROM forgecore.fc_user u LEFT JOIN forgecore.fc_user_role ur ON ur.user_id = u.id AND ur.organization_id = u.organization_id LEFT JOIN forgecore.fc_role r ON r.id = ur.role_id AND r.organization_id = u.organization_id WHERE u.organization_id = ? AND u.id = ? GROUP BY u.id", (rs, row) -> new UserView(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class), rs.getString("username"), rs.getString("display_name"), rs.getString("email"), rs.getString("status"), strings(rs.getArray("roles"))), org, id).getFirst(); }
  private RoleView role(ResultSet rs) throws SQLException { return new RoleView(rs.getObject("id", UUID.class), rs.getString("role_code"), rs.getString("name"), rs.getString("description"), rs.getBoolean("is_system"), strings(rs.getArray("permissions"))); }
  private List<String> strings(java.sql.Array array) throws SQLException { if (array == null) return List.of(); Object value = array.getArray(); if (value instanceof Object[] objects) return Arrays.stream(objects).map(String::valueOf).toList(); return List.of(); }
  private void audit(JdbcTemplate jdbc, UUID org, UUID actor, String action, String type, UUID id) { jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, 'user', ?, ?, ?, ?, '{}'::jsonb)", org, actor, action, type, id); }
  private static boolean blank(String s) { return s == null || s.isBlank(); }
  public record UserView(UUID id, UUID organizationId, String username, String displayName, String email, String status, List<String> roles) {}
  public record RoleView(UUID id, String roleCode, String name, String description, boolean system, List<String> permissions) {}
  public record MemberView(UUID projectId, UUID userId, String username, String displayName, String memberRole, java.time.Instant joinedAt) {}
  public record CreateUser(String username, String displayName, String email, String password, Boolean mustChangePassword, List<String> roleCodes) {}
  public record CreateRole(String roleCode, String name, String description, List<String> permissions) {}
  public record AddMember(UUID userId, String memberRole) {}
}

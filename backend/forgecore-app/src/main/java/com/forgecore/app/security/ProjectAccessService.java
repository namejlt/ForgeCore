package com.forgecore.app.security;
import com.forgecore.app.persistence.TenantDatabase;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
@Component("projectAccess")
public class ProjectAccessService {
  private final TenantDatabase db;
  public ProjectAccessService(TenantDatabase db) { this.db = db; }
  public boolean isAdmin(Authentication auth) { Jwt jwt = jwt(auth); if (jwt == null) return false; List<String> roles = jwt.getClaimAsStringList("roles"); return roles != null && roles.contains("ADMIN"); }
  public boolean can(Authentication auth, UUID projectId) {
    Jwt jwt = jwt(auth);
    if (jwt == null) return false;
    if (isAdmin(auth)) return true;
    if (projectId == null) return false;
    try {
      UUID org = UUID.fromString(jwt.getClaimAsString("org_id"));
      UUID user = UUID.fromString(jwt.getSubject());
      Integer count = db.inTenant(org, jdbc -> jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project_member WHERE organization_id = ? AND project_id = ? AND user_id = ?", Integer.class, org, projectId, user));
      return count != null && count > 0;
    } catch (RuntimeException ex) { return false; }
  }
  public boolean canManageProject(Authentication auth, UUID projectId) { return hasProjectRole(auth, projectId, Set.of("owner","manager")); }
  public boolean canCreateRun(Authentication auth, UUID projectId) { return hasProjectRole(auth, projectId, Set.of("owner","manager","product","developer","tester")); }
  private boolean hasProjectRole(Authentication auth, UUID projectId, Set<String> roles) { Jwt jwt = jwt(auth); if (jwt == null || projectId == null) return false; if (isAdmin(auth)) return true; try { UUID org = UUID.fromString(jwt.getClaimAsString("org_id")); UUID user = UUID.fromString(jwt.getSubject()); List<String> found = db.inTenant(org, jdbc -> jdbc.query("SELECT member_role FROM forgecore.fc_project_member WHERE organization_id = ? AND project_id = ? AND user_id = ?", (rs, row) -> rs.getString(1), org, projectId, user)); return !found.isEmpty() && roles.contains(found.getFirst()); } catch (RuntimeException ex) { return false; } }
  public boolean canRequirement(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_requirement WHERE id = ? AND deleted_at IS NULL", id, false); }
  public boolean canRun(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_workflow_run WHERE id = ?", id, false); }
  public boolean canArtifact(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_artifact WHERE id = ?", id, false); }
  public boolean canTask(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_development_task WHERE id = ?", id, false); }
  public boolean canDelivery(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_delivery WHERE id = ?", id, false); }
  public boolean canDeployment(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_deployment_record WHERE id = ?", id, false); }
  public boolean canDocument(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_knowledge_document WHERE id = ?", id, true); }
  public boolean canReview(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_code_review WHERE id = ?", id, false); }
  public boolean canCheck(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_quality_check WHERE id = ?", id, false); }
  public boolean canApproval(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_approval WHERE id = ?", id, false); }
  public boolean canAgent(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_agent_definition WHERE id = ?", id, true); }
  public boolean canConversation(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_conversation_session WHERE id = ?", id, false); }
  public boolean canWorkflow(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_workflow_definition WHERE id = ?", id, true); }
  public boolean canRunSchedule(Authentication auth, UUID id) { return canForColumn(auth, "SELECT project_id FROM forgecore.fc_run_schedule WHERE id = ?", id, false); }
  public boolean canWorkflowVersion(Authentication auth, UUID id) { return canForColumn(auth, "SELECT w.project_id FROM forgecore.fc_workflow_version v JOIN forgecore.fc_workflow_definition w ON w.id = v.workflow_id AND w.organization_id = v.organization_id WHERE v.id = ?", id, true); }
  private boolean canForColumn(Authentication auth, String sql, UUID id, boolean allowOrgScope) {
    Jwt jwt = jwt(auth);
    if (jwt == null || id == null) return false;
    if (isAdmin(auth)) return true;
    try {
      UUID org = UUID.fromString(jwt.getClaimAsString("org_id"));
      List<UUID> projectIds = db.inTenant(org, jdbc -> jdbc.query(sql, (rs, row) -> rs.getObject(1, UUID.class), id));
      if (projectIds.isEmpty()) return false;
      UUID projectId = projectIds.getFirst();
      return projectId == null ? allowOrgScope : can(auth, projectId);
    } catch (RuntimeException ex) { return false; }
  }
  private static Jwt jwt(Authentication auth) { return auth != null && auth.getPrincipal() instanceof Jwt jwt ? jwt : null; }
}

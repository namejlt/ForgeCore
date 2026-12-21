package com.forgecore.app.project;
import com.forgecore.app.gitlab.GitLabPort;
import com.forgecore.app.persistence.TenantDatabase;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class RepositoryService {
  private static final Set<String> ROLES = Set.of("primary","frontend","backend","shared","infra");
  private final TenantDatabase db; private final GitLabPort gitlab;
  public RepositoryService(TenantDatabase db, GitLabPort gitlab) { this.db = db; this.gitlab = gitlab; }
  public List<RepositoryView> list(UUID org, UUID projectId) { return db.inTenant(org, jdbc -> jdbc.query("SELECT r.*, pr.project_id, pr.repository_role, pr.is_primary FROM forgecore.fc_repository r JOIN forgecore.fc_project_repository pr ON pr.repository_id = r.id AND pr.organization_id = r.organization_id WHERE r.organization_id = ? AND pr.project_id = ? ORDER BY pr.is_primary DESC, r.created_at", (rs, row) -> view(rs), org, projectId)); }
  public RepositoryView link(UUID org, UUID user, UUID projectId, LinkRepository request) {
    validate(request);
    return db.inTenant(org, jdbc -> {
      Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, projectId); if (count == null || count == 0) throw new IllegalArgumentException("Project not found");
      UUID repoId = jdbc.query("SELECT id FROM forgecore.fc_repository WHERE organization_id = ? AND gitlab_instance_url = ? AND gitlab_project_id = ?", (rs, row) -> rs.getObject(1, UUID.class), org, request.gitlabInstanceUrl(), request.gitlabProjectId()).stream().findFirst().orElse(null);
      if (repoId == null) { repoId = UUID.randomUUID(); jdbc.update("INSERT INTO forgecore.fc_repository(id, organization_id, provider, gitlab_instance_url, gitlab_project_id, namespace_path, project_path, clone_url, web_url, default_branch, credential_secret_ref, credential_type, credential_expires_at, status, created_by) VALUES (?, ?, 'gitlab', ?, ?, ?, ?, ?, ?, ?, ?, 'project_access_token', ?, 'active', ?)", repoId, org, request.gitlabInstanceUrl(), request.gitlabProjectId(), request.namespacePath(), request.projectPath(), request.cloneUrl(), request.webUrl(), blank(request.defaultBranch()) ? "main" : request.defaultBranch(), request.credentialSecretRef(), request.credentialExpiresAt(), user); }
      else { jdbc.update("UPDATE forgecore.fc_repository SET namespace_path = ?, project_path = ?, clone_url = ?, web_url = ?, default_branch = ?, credential_secret_ref = ?, credential_expires_at = ?, status = 'active', updated_at = now() WHERE organization_id = ? AND id = ?", request.namespacePath(), request.projectPath(), request.cloneUrl(), request.webUrl(), blank(request.defaultBranch()) ? "main" : request.defaultBranch(), request.credentialSecretRef(), request.credentialExpiresAt(), org, repoId); }
      UUID linkedRepoId = repoId;
      boolean primary = Boolean.TRUE.equals(request.primary()); if (primary) jdbc.update("UPDATE forgecore.fc_project_repository SET is_primary = false WHERE organization_id = ? AND project_id = ?", org, projectId);
      jdbc.update("INSERT INTO forgecore.fc_project_repository(organization_id, project_id, repository_id, repository_role, is_primary) VALUES (?, ?, ?, ?, ?) ON CONFLICT (project_id, repository_id) DO UPDATE SET repository_role = EXCLUDED.repository_role, is_primary = EXCLUDED.is_primary", org, projectId, linkedRepoId, blank(request.repositoryRole()) ? "primary" : request.repositoryRole(), primary);
      audit(jdbc, org, projectId, user, "repository.linked", linkedRepoId, Map.of("gitlabProjectId", request.gitlabProjectId()));
      return list(org, projectId).stream().filter(v -> v.id().equals(linkedRepoId)).findFirst().orElseThrow(() -> new IllegalStateException("Linked repository not found"));
    });
  }
  public RepositoryCheck check(UUID org, UUID user, UUID projectId, UUID repositoryId) {
    RepositoryInfo info = db.inTenant(org, jdbc -> jdbc.query("SELECT r.id, r.gitlab_instance_url, r.gitlab_project_id, r.credential_secret_ref FROM forgecore.fc_repository r JOIN forgecore.fc_project_repository pr ON pr.repository_id = r.id AND pr.organization_id = r.organization_id WHERE r.organization_id = ? AND r.id = ? AND pr.project_id = ?", (rs, row) -> new RepositoryInfo(rs.getObject("id", UUID.class), rs.getString("gitlab_instance_url"), rs.getLong("gitlab_project_id"), rs.getString("credential_secret_ref")), org, repositoryId, projectId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Repository is not linked to project")));
    boolean reachable; String error = null;
    try { reachable = gitlab.checkProject(info.instanceUrl(), info.gitlabProjectId(), info.secretRef()); } catch (RuntimeException ex) { reachable = false; error = ex.getMessage() == null ? "Repository connectivity check failed" : ex.getMessage(); }
    boolean finalReachable = reachable; String finalError = error;
    return db.inTenant(org, jdbc -> { jdbc.update("UPDATE forgecore.fc_repository SET status = ?, updated_at = now() WHERE organization_id = ? AND id = ?", finalReachable ? "active" : "invalid", org, repositoryId); audit(jdbc, org, projectId, user, "repository.checked", repositoryId, Map.of("reachable", finalReachable)); return new RepositoryCheck(repositoryId, finalReachable, finalReachable ? "active" : "invalid", finalError); });
  }
  public void unlink(UUID org, UUID user, UUID projectId, UUID repositoryId) { db.inTenant(org, jdbc -> { int deleted = jdbc.update("DELETE FROM forgecore.fc_project_repository WHERE organization_id = ? AND project_id = ? AND repository_id = ?", org, projectId, repositoryId); if (deleted == 0) throw new IllegalArgumentException("Repository is not linked to project"); audit(jdbc, org, projectId, user, "repository.unlinked", repositoryId, Map.of()); return null; }); }
  private void validate(LinkRepository r) { if (r == null || r.gitlabInstanceUrl() == null || !(r.gitlabInstanceUrl().startsWith("http://") || r.gitlabInstanceUrl().startsWith("https://"))) throw new IllegalArgumentException("gitlabInstanceUrl must be an HTTP(S) URL"); if (r.gitlabProjectId() <= 0 || blank(r.projectPath()) || blank(r.cloneUrl()) || blank(r.credentialSecretRef())) throw new IllegalArgumentException("gitlabProjectId, projectPath, cloneUrl and credentialSecretRef are required"); if (!r.credentialSecretRef().matches("^(env|file|vault|k8s):.+")) throw new IllegalArgumentException("credentialSecretRef must use env:, file:, vault: or k8s: scheme"); if (r.repositoryRole() != null && !ROLES.contains(r.repositoryRole())) throw new IllegalArgumentException("Unsupported repositoryRole"); }
  private RepositoryView view(ResultSet rs) throws SQLException { return new RepositoryView(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getString("provider"), rs.getString("gitlab_instance_url"), rs.getLong("gitlab_project_id"), rs.getString("project_path"), rs.getString("clone_url"), rs.getString("web_url"), rs.getString("default_branch"), rs.getString("repository_role"), rs.getBoolean("is_primary"), rs.getString("status"), rs.getTimestamp("created_at").toInstant()); }
  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID user, String action, UUID repoId, Map<String,Object> metadata) { jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, ?, 'user', ?, ?, 'repository', ?, ?::jsonb)", org, project, user, action, repoId, write(metadata)); }
  private String write(Object value) { try { return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(value == null ? Map.of() : value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  private static boolean blank(String s) { return s == null || s.isBlank(); }
  private record RepositoryInfo(UUID id, String instanceUrl, long gitlabProjectId, String secretRef) {}
  public record RepositoryCheck(UUID repositoryId, boolean reachable, String status, String message) {}
  public record LinkRepository(String gitlabInstanceUrl, long gitlabProjectId, String namespacePath, String projectPath, String cloneUrl, String webUrl, String defaultBranch, String credentialSecretRef, Instant credentialExpiresAt, String repositoryRole, Boolean primary) {}
}

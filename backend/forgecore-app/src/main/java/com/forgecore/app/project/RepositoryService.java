package com.forgecore.app.project;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.gitlab.GitLabPort;
import com.forgecore.app.persistence.TenantDatabase;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class RepositoryService {
  private static final Set<String> ROLES = Set.of("primary", "frontend", "backend", "shared", "infra");
  private final TenantDatabase db;
  private final GitLabPort gitlab;
  private final LocalGitService localGit;

  @Autowired
  public RepositoryService(TenantDatabase db, GitLabPort gitlab, LocalGitService localGit) {
    this.db = db;
    this.gitlab = gitlab;
    this.localGit = localGit;
  }

  public RepositoryService(TenantDatabase db, GitLabPort gitlab) {
    this(db, gitlab, new LocalGitService());
  }

  public List<RepositoryView> list(UUID org, UUID projectId) {
    return db.inTenant(org, jdbc -> jdbc.query(
        "SELECT r.*, pr.project_id, pr.repository_role, pr.is_primary "
            + "FROM forgecore.fc_repository r "
            + "JOIN forgecore.fc_project_repository pr ON pr.repository_id = r.id "
            + "AND pr.organization_id = r.organization_id "
            + "WHERE r.organization_id = ? AND pr.project_id = ? "
            + "ORDER BY pr.is_primary DESC, r.created_at",
        (rs, row) -> view(rs), org, projectId));
  }

  public RepositoryView link(UUID org, UUID user, UUID projectId, LinkRepository request) {
    if (request == null) throw new IllegalArgumentException("repository request is required");
    String provider = resolveProvider(request);
    validate(provider, request);
    requireProject(org, projectId);
    Path localPath = null;
    LocalGitService.InitResult local = null;
    if ("local".equals(provider)) {
      localPath = Path.of(request.localPath()).toAbsolutePath().normalize();
      local = localGit.ensureRepository(localPath, request.defaultBranch(), request.projectPath(), Boolean.TRUE.equals(request.initializeLocal()));
    }
    final String resolvedProvider = provider;
    final Path resolvedPath = localPath;
    final LocalGitService.InitResult localInit = local;
    return db.inTenant(org, jdbc -> {
      UUID repoId = findExisting(jdbc, org, resolvedProvider, request, resolvedPath);
      if ("local".equals(resolvedProvider)) {
        String localUrl = "local://" + resolvedPath.toString().replace('\\', '/');
        String parent = resolvedPath.getParent() == null ? "local" : resolvedPath.getParent().toString();
        String repoName = resolvedPath.getFileName() == null ? "local-repository" : resolvedPath.getFileName().toString();
        if (repoId == null) {
          repoId = UUID.randomUUID();
          jdbc.update(
              "INSERT INTO forgecore.fc_repository("
                  + "id, organization_id, provider, gitlab_instance_url, gitlab_project_id, "
                  + "namespace_path, project_path, clone_url, web_url, default_branch, "
                  + "credential_secret_ref, credential_type, status, local_path, created_by) "
                  + "VALUES (?, ?, 'local', ?, 0, ?, ?, ?, ?, ?, NULL, 'none', 'active', ?, ?)",
              repoId, org, localUrl, parent, repoName, resolvedPath.toString(), resolvedPath.toString(),
              localInit.branch(), resolvedPath.toString(), user);
        } else {
          jdbc.update(
              "UPDATE forgecore.fc_repository SET provider = 'local', gitlab_instance_url = ?, "
                  + "gitlab_project_id = 0, namespace_path = ?, project_path = ?, clone_url = ?, web_url = ?, "
                  + "default_branch = ?, credential_secret_ref = NULL, credential_type = 'none', "
                  + "local_path = ?, status = 'active', updated_at = now() "
                  + "WHERE organization_id = ? AND id = ?",
              localUrl, parent, repoName, resolvedPath.toString(), resolvedPath.toString(), localInit.branch(),
              resolvedPath.toString(), org, repoId);
        }
      } else {
        if (repoId == null) {
          repoId = UUID.randomUUID();
          jdbc.update(
              "INSERT INTO forgecore.fc_repository("
                  + "id, organization_id, provider, gitlab_instance_url, gitlab_project_id, "
                  + "namespace_path, project_path, clone_url, web_url, default_branch, "
                  + "credential_secret_ref, credential_type, credential_expires_at, status, created_by) "
                  + "VALUES (?, ?, 'gitlab', ?, ?, ?, ?, ?, ?, ?, ?, 'project_access_token', ?, 'active', ?)",
              repoId, org, request.gitlabInstanceUrl(), request.gitlabProjectId() == null ? 0L : request.gitlabProjectId(), request.namespacePath(),
              request.projectPath(), request.cloneUrl(), request.webUrl(),
              blank(request.defaultBranch()) ? "main" : request.defaultBranch(),
              request.credentialSecretRef(), request.credentialExpiresAt(), user);
        } else {
          jdbc.update(
              "UPDATE forgecore.fc_repository SET namespace_path = ?, project_path = ?, clone_url = ?, "
                  + "web_url = ?, default_branch = ?, credential_secret_ref = ?, credential_expires_at = ?, "
                  + "local_path = NULL, status = 'active', updated_at = now() "
                  + "WHERE organization_id = ? AND id = ?",
              request.namespacePath(), request.projectPath(), request.cloneUrl(), request.webUrl(),
              blank(request.defaultBranch()) ? "main" : request.defaultBranch(),
              request.credentialSecretRef(), request.credentialExpiresAt(), org, repoId);
        }
      }
      UUID linkedRepoId = repoId;
      boolean primary = request.primary() == null
          ? jdbc.queryForObject(
              "SELECT count(*) FROM forgecore.fc_project_repository WHERE organization_id = ? AND project_id = ?",
              Integer.class, org, projectId) == 0
          : request.primary();
      if (primary) {
        jdbc.update("UPDATE forgecore.fc_project_repository SET is_primary = false WHERE organization_id = ? AND project_id = ?", org, projectId);
      }
      jdbc.update(
          "INSERT INTO forgecore.fc_project_repository(organization_id, project_id, repository_id, repository_role, is_primary) "
              + "VALUES (?, ?, ?, ?, ?) "
              + "ON CONFLICT (project_id, repository_id) DO UPDATE SET repository_role = EXCLUDED.repository_role, is_primary = EXCLUDED.is_primary",
          org, projectId, linkedRepoId, blank(request.repositoryRole()) ? "primary" : request.repositoryRole(), primary);
      audit(jdbc, org, projectId, user, "repository.linked", linkedRepoId, Map.of("provider", resolvedProvider));
      return list(org, projectId).stream().filter(item -> item.id().equals(linkedRepoId)).findFirst()
          .orElseThrow(() -> new IllegalStateException("Linked repository not found"));
    });
  }

  public RepositoryCheck check(UUID org, UUID user, UUID projectId, UUID repositoryId) {
    RepositoryInfo info = db.inTenant(org, jdbc -> jdbc.query(
        "SELECT r.id, r.provider, r.gitlab_instance_url, r.gitlab_project_id, r.credential_secret_ref, r.local_path "
            + "FROM forgecore.fc_repository r "
            + "JOIN forgecore.fc_project_repository pr ON pr.repository_id = r.id AND pr.organization_id = r.organization_id "
            + "WHERE r.organization_id = ? AND r.id = ? AND pr.project_id = ?",
        (rs, row) -> new RepositoryInfo(
            rs.getObject("id", UUID.class),
            rs.getString("provider"),
            rs.getString("gitlab_instance_url"),
            rs.getLong("gitlab_project_id"),
            rs.getString("credential_secret_ref"),
            rs.getString("local_path")),
        org, repositoryId, projectId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Repository is not linked to project")));
    boolean reachable;
    String message;
    if ("local".equalsIgnoreCase(info.provider())) {
      LocalGitService.CheckResult result = localGit.check(Path.of(info.localPath()));
      reachable = result.reachable();
      message = result.message();
    } else {
      try {
        reachable = gitlab.checkProject(info.instanceUrl(), info.gitlabProjectId(), info.secretRef());
        message = reachable ? "GitLab repository is reachable" : "GitLab repository is unreachable";
      } catch (RuntimeException ex) {
        reachable = false;
        message = ex.getMessage() == null ? "Repository connectivity check failed" : ex.getMessage();
      }
    }
    final boolean finalReachable = reachable;
    final String finalMessage = message;
    return db.inTenant(org, jdbc -> {
      jdbc.update("UPDATE forgecore.fc_repository SET status = ?, updated_at = now() WHERE organization_id = ? AND id = ?",
          finalReachable ? "active" : "invalid", org, repositoryId);
      audit(jdbc, org, projectId, user, "repository.checked", repositoryId,
          Map.of("reachable", finalReachable, "provider", info.provider()));
      return new RepositoryCheck(repositoryId, finalReachable, finalReachable ? "active" : "invalid", finalMessage);
    });
  }

  public void unlink(UUID org, UUID user, UUID projectId, UUID repositoryId) {
    db.inTenant(org, jdbc -> {
      int deleted = jdbc.update("DELETE FROM forgecore.fc_project_repository WHERE organization_id = ? AND project_id = ? AND repository_id = ?",
          org, projectId, repositoryId);
      if (deleted == 0) throw new IllegalArgumentException("Repository is not linked to project");
      audit(jdbc, org, projectId, user, "repository.unlinked", repositoryId, Map.of());
      return null;
    });
  }

  private UUID findExisting(JdbcTemplate jdbc, UUID org, String provider, LinkRepository request, Path localPath) {
    if ("local".equals(provider)) {
      return jdbc.query("SELECT id FROM forgecore.fc_repository WHERE organization_id = ? AND provider = 'local' AND local_path = ?",
          (rs, row) -> rs.getObject(1, UUID.class), org, localPath.toString()).stream().findFirst().orElse(null);
    }
    return jdbc.query(
        "SELECT id FROM forgecore.fc_repository WHERE organization_id = ? AND provider = 'gitlab' AND gitlab_instance_url = ? AND gitlab_project_id = ?",
        (rs, row) -> rs.getObject(1, UUID.class), org, request.gitlabInstanceUrl(), request.gitlabProjectId())
        .stream().findFirst().orElse(null);
  }

  private void requireProject(UUID org, UUID projectId) {
    db.inTenant(org, jdbc -> {
      Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL",
          Integer.class, org, projectId);
      if (count == null || count == 0) throw new IllegalArgumentException("Project not found");
      return null;
    });
  }

  private static String resolveProvider(LinkRepository request) {
    if (!blank(request.provider())) return request.provider().trim().toLowerCase(Locale.ROOT);
    return blank(request.localPath()) ? "gitlab" : "local";
  }

  private void validate(String provider, LinkRepository request) {
    if (!Set.of("gitlab", "local").contains(provider)) throw new IllegalArgumentException("Unsupported repository provider");
    if (request.repositoryRole() != null && !ROLES.contains(request.repositoryRole())) throw new IllegalArgumentException("Unsupported repositoryRole");
    if ("local".equals(provider)) {
      if (blank(request.localPath())) throw new IllegalArgumentException("localPath is required for a local Git repository");
      return;
    }
    if (request.gitlabInstanceUrl() == null
        || !(request.gitlabInstanceUrl().startsWith("http://") || request.gitlabInstanceUrl().startsWith("https://"))) {
      throw new IllegalArgumentException("gitlabInstanceUrl must be an HTTP(S) URL");
    }
    long gitlabProjectId = request.gitlabProjectId() == null ? 0L : request.gitlabProjectId();
    if (gitlabProjectId <= 0 || blank(request.projectPath()) || blank(request.cloneUrl()) || blank(request.credentialSecretRef())) {
      throw new IllegalArgumentException("gitlabProjectId, projectPath, cloneUrl and credentialSecretRef are required");
    }
    if (!request.credentialSecretRef().matches("^(env|file|vault|k8s):.+")) {
      throw new IllegalArgumentException("credentialSecretRef must use env:, file:, vault: or k8s: scheme");
    }
  }

  private RepositoryView view(ResultSet rs) throws SQLException {
    return new RepositoryView(
        rs.getObject("id", UUID.class),
        rs.getObject("project_id", UUID.class),
        rs.getString("provider"),
        rs.getString("gitlab_instance_url"),
        rs.getLong("gitlab_project_id"),
        rs.getString("project_path"),
        rs.getString("clone_url"),
        rs.getString("web_url"),
        rs.getString("default_branch"),
        rs.getString("repository_role"),
        rs.getBoolean("is_primary"),
        rs.getString("status"),
        rs.getString("local_path"),
        rs.getTimestamp("created_at").toInstant());
  }

  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID user, String action, UUID repoId, Map<String,Object> metadata) {
    jdbc.update(
        "INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, metadata) "
            + "VALUES (?, ?, 'user', ?, ?, 'repository', ?, ?::jsonb)",
        org, project, user, action, repoId, write(metadata));
  }

  private String write(Object value) {
    try { return new ObjectMapper().writeValueAsString(value == null ? Map.of() : value); }
    catch (Exception ex) { throw new IllegalArgumentException(ex); }
  }

  private static boolean blank(String value) { return value == null || value.isBlank(); }

  private record RepositoryInfo(UUID id, String provider, String instanceUrl, long gitlabProjectId, String secretRef, String localPath) {}
  public record RepositoryCheck(UUID repositoryId, boolean reachable, String status, String message) {}
  public record LinkRepository(
      String provider,
      String gitlabInstanceUrl,
      Long gitlabProjectId,
      String namespacePath,
      String projectPath,
      String cloneUrl,
      String webUrl,
      String defaultBranch,
      String credentialSecretRef,
      Instant credentialExpiresAt,
      String repositoryRole,
      Boolean primary,
      String localPath,
      Boolean initializeLocal
  ) {
    public LinkRepository(
        String gitlabInstanceUrl,
        long gitlabProjectId,
        String namespacePath,
        String projectPath,
        String cloneUrl,
        String webUrl,
        String defaultBranch,
        String credentialSecretRef,
        Instant credentialExpiresAt,
        String repositoryRole,
        Boolean primary) {
      this("gitlab", gitlabInstanceUrl, gitlabProjectId, namespacePath, projectPath, cloneUrl, webUrl,
          defaultBranch, credentialSecretRef, credentialExpiresAt, repositoryRole, primary, null, null);
    }
  }
}

package com.forgecore.app.executor;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.app.secret.SecretResolver;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
@Service
public class GitWorkspaceService {
  private final TenantDatabase db; private final SecretResolver secrets; private final Path workspaceRoot;
  public GitWorkspaceService(TenantDatabase db, SecretResolver secrets, @Value("${forgecore.executor.workspace-root:./.forgecore-data/workspaces}") String workspaceRoot) { this.db = db; this.secrets = secrets; this.workspaceRoot = Path.of(workspaceRoot).toAbsolutePath().normalize(); }
  public WorkspaceContext prepare(UUID org, UUID projectId, UUID runId, UUID attemptId, List<UUID> selectedRepositories) {
    Path workspace = workspaceRoot.resolve(org.toString()).resolve(runId.toString()).resolve(attemptId.toString()).normalize();
    try { Files.createDirectories(workspace); } catch (IOException ex) { throw new IllegalStateException("Cannot create workspace", ex); }
    List<RepositoryInfo> linked = db.inTenant(org, jdbc -> jdbc.query("SELECT r.id, r.clone_url, r.default_branch, r.credential_secret_ref FROM forgecore.fc_repository r JOIN forgecore.fc_project_repository pr ON pr.repository_id = r.id AND pr.organization_id = r.organization_id WHERE r.organization_id = ? AND pr.project_id = ? AND r.status = 'active' ORDER BY pr.is_primary DESC, r.created_at", (rs, row) -> new RepositoryInfo(rs.getObject("id", UUID.class), rs.getString("clone_url"), rs.getString("default_branch"), rs.getString("credential_secret_ref")), org, projectId));
    List<RepositoryInfo> repositories = new ArrayList<>();
    if (selectedRepositories != null && !selectedRepositories.isEmpty()) {
      Map<UUID,RepositoryInfo> byId = new LinkedHashMap<>(); linked.forEach(r -> byId.put(r.id(), r));
      for (UUID id : selectedRepositories.stream().filter(Objects::nonNull).distinct().toList()) { RepositoryInfo repo = byId.get(id); if (repo == null) throw new IllegalArgumentException("Selected repository does not belong to project: " + id); repositories.add(repo); }
    } else if (!linked.isEmpty()) repositories.add(linked.getFirst());
    if (repositories.isEmpty()) return new WorkspaceContext(workspace, List.of());
    String branch = "forgecore/run/" + runId; List<RepoCheckout> checkouts = new ArrayList<>();
    for (RepositoryInfo repo : repositories) {
      Path checkout = repositories.size() == 1 ? workspace : workspace.resolve(repo.id().toString());
      try { if (repositories.size() > 1) Files.createDirectories(checkout.getParent()); } catch (IOException ex) { throw new IllegalStateException("Cannot create repository directory", ex); }
      runGit(List.of("clone", "--no-tags", "--single-branch", "--branch", repo.defaultBranch(), repo.cloneUrl(), checkout.toString()), checkout.getParent(), repo.secretRef());
      runGit(List.of("-C", checkout.toString(), "checkout", "-B", branch), checkout.getParent(), repo.secretRef());
      String baseCommit = runGit(List.of("-C", checkout.toString(), "rev-parse", "HEAD"), checkout.getParent(), repo.secretRef()).trim();
      checkouts.add(new RepoCheckout(repo, checkout, branch, baseCommit, repositories.size() == 1 ? "." : repo.id().toString()));
    }
    return new WorkspaceContext(workspace, List.copyOf(checkouts));
  }
  public FinalizeResult finalizeRun(WorkspaceContext context, UUID runId) {
    if (context == null || context.repositories().isEmpty()) return new FinalizeResult(null, null, null, List.of(), false, "No repository bound", List.of());
    List<RepositoryFinalize> results = new ArrayList<>(); List<String> allChanged = new ArrayList<>(); boolean anyPushed = false; String firstBase = null, firstCommit = null;
    for (RepoCheckout checkout : context.repositories()) {
      RepositoryFinalize result = finalizeCheckout(checkout, runId); results.add(result); anyPushed |= result.pushed(); allChanged.addAll(result.changedFiles()); if (firstBase == null) { firstBase = result.baseCommit(); firstCommit = result.commitSha(); }
    }
    String message = results.stream().anyMatch(r -> r.commitSha() != null) ? (anyPushed ? "pushed" : "commit created") : "No code changes";
    return new FinalizeResult("forgecore/run/" + runId, firstBase, firstCommit, allChanged.stream().distinct().toList(), anyPushed, message, List.copyOf(results));
  }
  private RepositoryFinalize finalizeCheckout(RepoCheckout checkout, UUID runId) {
    Path workDir = checkout.path().getParent(); String branch = checkout.branch();
    String status = runGit(List.of("-C", checkout.path().toString(), "status", "--porcelain"), workDir, checkout.repository().secretRef());
    if (status.isBlank()) return new RepositoryFinalize(checkout.repository().id(), checkout.relativePath(), branch, checkout.baseCommit(), null, List.of(), false, "No code changes");
    runGit(List.of("-C", checkout.path().toString(), "add", "-A"), workDir, checkout.repository().secretRef());
    runGit(List.of("-C", checkout.path().toString(), "-c", "user.name=ForgeCore", "-c", "user.email=forgecore@local", "commit", "-m", "feat: ForgeCore run " + runId.toString().substring(0, 8)), workDir, checkout.repository().secretRef());
    String commitSha = runGit(List.of("-C", checkout.path().toString(), "rev-parse", "HEAD"), workDir, checkout.repository().secretRef()).trim();
    List<String> changed = runGit(List.of("-C", checkout.path().toString(), "show", "--pretty=format:", "--name-only", "HEAD"), workDir, checkout.repository().secretRef()).lines().map(String::trim).filter(s -> !s.isBlank()).distinct().toList();
    boolean pushed = false; String message = "commit created";
    if (checkout.repository().secretRef() != null && !checkout.repository().secretRef().isBlank()) { runGit(List.of("-C", checkout.path().toString(), "push", "-u", "origin", branch), workDir, checkout.repository().secretRef()); pushed = true; message = "pushed"; }
    return new RepositoryFinalize(checkout.repository().id(), checkout.relativePath(), branch, checkout.baseCommit(), commitSha, changed, pushed, message);
  }
  private String runGit(List<String> args, Path workDir, String secretRef) {
    Path askpass = null; Path outputFile = null;
    try {
      ProcessBuilder pb = new ProcessBuilder(new ArrayList<>(List.of("git")) {{ addAll(args); }}); if (workDir != null) pb.directory(workDir.toFile()); pb.redirectErrorStream(true); pb.environment().put("GIT_TERMINAL_PROMPT", "0");
      String token = secretRef == null || secretRef.isBlank() ? null : secrets.resolve(secretRef);
      if (token != null) { askpass = Files.createTempFile("forgecore-git-askpass-", ".sh"); Files.writeString(askpass, "#!/bin/sh\ncase \"$1\" in *Username*) printf '%s\\n' oauth2;; *) printf '%s\\n' \"$FORGECORE_GIT_TOKEN\";; esac\n", StandardCharsets.UTF_8); try { Files.setPosixFilePermissions(askpass, PosixFilePermissions.fromString("rwx------")); } catch (UnsupportedOperationException ignored) {} pb.environment().put("GIT_ASKPASS", askpass.toString()); pb.environment().put("FORGECORE_GIT_TOKEN", token); }
      outputFile = Files.createTempFile("forgecore-git-output-", ".log"); pb.redirectOutput(outputFile.toFile()); Process process = pb.start(); boolean finished = process.waitFor(Duration.ofSeconds(120).toMillis(), TimeUnit.MILLISECONDS); if (!finished) { process.destroyForcibly(); throw new IllegalStateException("Git command timed out: " + args.getFirst()); }
      String output = Files.readString(outputFile, StandardCharsets.UTF_8); if (process.exitValue() != 0) throw new IllegalStateException("Git command failed (" + String.join(" ", args.subList(0, Math.min(args.size(), 3))) + "): " + redact(output, token)); return output;
    } catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException("Git command interrupted", ex); }
    catch (IOException ex) { throw new IllegalStateException("Cannot execute git", ex); }
    finally { try { if (askpass != null) Files.deleteIfExists(askpass); if (outputFile != null) Files.deleteIfExists(outputFile); } catch (IOException ignored) {} }
  }
  private static String redact(String value, String token) { if (value == null) return ""; String redacted = token == null ? value : value.replace(token, "[REDACTED]"); return redacted.substring(0, Math.min(4000, redacted.length())); }
  public record RepositoryInfo(UUID id, String cloneUrl, String defaultBranch, String secretRef) {}
  public record RepoCheckout(RepositoryInfo repository, Path path, String branch, String baseCommit, String relativePath) {}
  public record WorkspaceContext(Path workspace, List<RepoCheckout> repositories) {}
  public record RepositoryFinalize(UUID repositoryId, String path, String sourceBranch, String baseCommit, String commitSha, List<String> changedFiles, boolean pushed, String message) {}
  public record FinalizeResult(String sourceBranch, String baseCommit, String commitSha, List<String> changedFiles, boolean pushed, String message, List<RepositoryFinalize> repositories) {}
}

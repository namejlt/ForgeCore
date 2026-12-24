package com.forgecore.app.executor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.app.project.LocalGitService;
import com.forgecore.app.secret.SecretResolver;
import com.forgecore.runner.ProcessEnvironment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class GitWorkspaceService {
  private static final String RUN_MARKER = ".forgecore-run-context.json";
  private final TenantDatabase db;
  private final SecretResolver secrets;
  private final SandboxSupport sandbox;
  private final Path workspaceRoot;
  private final LocalGitService localGit = new LocalGitService();
  private final ObjectMapper markerJson = new ObjectMapper();
  private final ConcurrentMap<UUID, WorkspaceContext> activeWorkspaces = new ConcurrentHashMap<>();
  private final ConcurrentMap<UUID, Object> workspaceLocks = new ConcurrentHashMap<>();

  @Autowired
  public GitWorkspaceService(
      TenantDatabase db,
      SecretResolver secrets,
      SandboxSupport sandbox,
      @Value("${forgecore.executor.workspace-root:./.forgecore-data/workspaces}") String workspaceRoot) {
    this.db = db;
    this.secrets = secrets;
    this.sandbox = sandbox;
    this.workspaceRoot = Path.of(workspaceRoot).toAbsolutePath().normalize();
  }

  public GitWorkspaceService(TenantDatabase db, SecretResolver secrets, String workspaceRoot) {
    this(db, secrets, SandboxSupport.disabled(), workspaceRoot);
  }

  public WorkspaceContext prepare(UUID org, UUID projectId, UUID runId, UUID attemptId, List<UUID> selectedRepositories) {
    WorkspaceContext cached = activeWorkspaces.get(runId);
    if (cached != null) return cached;
    Object lock = workspaceLocks.computeIfAbsent(runId, ignored -> new Object());
    synchronized (lock) {
      cached = activeWorkspaces.get(runId);
      if (cached != null) return cached;
      Path runRoot = workspaceRoot.resolve(org.toString()).resolve(runId.toString()).normalize();
      Path workspace = runRoot.resolve("workspace").normalize();
      try {
        Files.createDirectories(workspace);
      } catch (IOException ex) {
        throw new IllegalStateException("Cannot create workspace", ex);
      }
      RunMarker marker = readMarker(runRoot.resolve(RUN_MARKER));
      List<RepositoryInfo> linked = db.inTenant(org, jdbc -> jdbc.query(
          "SELECT r.id, r.provider, r.clone_url, r.default_branch, r.credential_secret_ref, r.local_path "
              + "FROM forgecore.fc_repository r JOIN forgecore.fc_project_repository pr ON pr.repository_id = r.id AND pr.organization_id = r.organization_id "
              + "WHERE r.organization_id = ? AND pr.project_id = ? AND r.status = 'active' ORDER BY pr.is_primary DESC, r.created_at",
          (rs, row) -> new RepositoryInfo(
              rs.getObject("id", UUID.class),
              rs.getString("provider"),
              rs.getString("clone_url"),
              rs.getString("default_branch"),
              rs.getString("credential_secret_ref"),
              rs.getString("local_path")),
          org, projectId));
      List<RepositoryInfo> repositories;
      if (marker != null && marker.repositories() != null && !marker.repositories().isEmpty()) {
        Map<UUID, RepositoryInfo> byId = linked.stream().collect(Collectors.toMap(RepositoryInfo::id, item -> item, (a, b) -> a, LinkedHashMap::new));
        repositories = new ArrayList<>();
        for (MarkerRepository item : marker.repositories()) {
          RepositoryInfo repository = byId.get(item.repositoryId());
          if (repository == null) throw new IllegalArgumentException("Repository is no longer linked to project: " + item.repositoryId());
          repositories.add(repository);
        }
      } else {
        repositories = selectRepositories(linked, selectedRepositories);
      }
      String branch = marker != null && notBlank(marker.branch()) ? marker.branch() : "forgecore/run/" + runId;
      List<RepoCheckout> checkouts = new ArrayList<>();
      List<MarkerRepository> markerRepositories = new ArrayList<>();
      for (RepositoryInfo repository : repositories) {
        Path checkout = repositories.size() == 1 ? workspace : workspace.resolve(repository.id().toString()).normalize();
        String baseCommit = markerBaseCommit(marker, repository.id());
        try {
          if (repositories.size() > 1) Files.createDirectories(checkout.getParent());
        } catch (IOException ex) {
          throw new IllegalStateException("Cannot create repository directory", ex);
        }
        if (!Files.exists(checkout.resolve(".git"))) {
          runGit(List.of("clone", "--no-tags", "--single-branch", "--branch", repository.defaultBranch(), repository.cloneUrl(), checkout.toString()), checkout.getParent(), repository.secretRef());
          runGit(List.of("-C", checkout.toString(), "checkout", "-B", branch), checkout.getParent(), repository.secretRef());
          if (!notBlank(baseCommit)) baseCommit = runGit(List.of("-C", checkout.toString(), "rev-parse", "HEAD"), checkout.getParent(), repository.secretRef()).trim();
        } else {
          boolean branchExists = branchExists(checkout, branch);
          if (branchExists) {
            runGit(List.of("-C", checkout.toString(), "checkout", branch), checkout.getParent(), repository.secretRef());
          } else {
            runGit(List.of("-C", checkout.toString(), "checkout", "-B", branch), checkout.getParent(), repository.secretRef());
          }
          if (!notBlank(baseCommit)) baseCommit = mergeBase(checkout, repository.defaultBranch());
        }
        String relative = repositories.size() == 1 ? "." : repository.id().toString();
        checkouts.add(new RepoCheckout(repository, checkout, branch, baseCommit, relative));
        markerRepositories.add(new MarkerRepository(repository.id(), baseCommit, relative));
      }
      WorkspaceContext context = new WorkspaceContext(workspace, List.copyOf(checkouts));
      writeMarker(runRoot.resolve(RUN_MARKER), new RunMarker(branch, List.copyOf(markerRepositories)));
      activeWorkspaces.put(runId, context);
      return context;
    }
  }

  public FinalizeResult finalizeRun(WorkspaceContext context, UUID runId) {
    if (context == null || context.repositories().isEmpty()) return new FinalizeResult(null, null, null, List.of(), false, "No repository bound", List.of());
    List<RepositoryFinalize> results = new ArrayList<>();
    List<String> allChanged = new ArrayList<>();
    boolean anyPushed = false;
    String firstBase = null;
    String firstCommit = null;
    for (RepoCheckout checkout : context.repositories()) {
      RepositoryFinalize result = finalizeCheckout(checkout, runId);
      results.add(result);
      anyPushed |= result.pushed();
      allChanged.addAll(result.changedFiles());
      if (firstBase == null) {
        firstBase = result.baseCommit();
        firstCommit = result.commitSha();
      }
    }
    String message = results.stream().anyMatch(item -> item.commitSha() != null)
        ? (anyPushed ? "pushed" : "commit created")
        : "No code changes";
    return new FinalizeResult("forgecore/run/" + runId, firstBase, firstCommit, allChanged.stream().distinct().toList(), anyPushed, message, List.copyOf(results));
  }

  public CommandResult runCommands(Path workspace, List<String> commands, Duration timeout) {
    if (commands == null || commands.isEmpty()) return new CommandResult(true, 0, false, "", 0L, List.of());
    List<CommandPart> parts = new ArrayList<>();
    long started = System.nanoTime();
    StringBuilder combined = new StringBuilder();
    int lastExit = 0;
    boolean timedOut = false;
    boolean success = true;
    for (String raw : commands) {
      String command = raw == null ? "" : raw.trim();
      if (command.isEmpty()) continue;
      CommandPart part = runShell(workspace, command, timeout == null ? Duration.ofSeconds(600) : timeout);
      parts.add(part);
      combined.append("$ ").append(command).append('\n').append(part.output()).append('\n');
      lastExit = part.exitCode();
      timedOut |= part.timedOut();
      if (!part.success()) {
        success = false;
        break;
      }
    }
    String output = combined.toString();
    if (output.length() > 30000) output = output.substring(output.length() - 30000);
    return new CommandResult(success, lastExit, timedOut, output, (System.nanoTime() - started) / 1_000_000L, List.copyOf(parts));
  }

  private RepositoryFinalize finalizeCheckout(RepoCheckout checkout, UUID runId) {
    Path workDir = checkout.path().getParent();
    String branch = checkout.branch();
    String status = runGit(List.of("-C", checkout.path().toString(), "status", "--porcelain"), workDir, checkout.repository().secretRef());
    if (status.isBlank()) {
      return new RepositoryFinalize(checkout.repository().id(), checkout.relativePath(), branch, checkout.baseCommit(), null, List.of(), false, false, "No code changes");
    }
    runGit(List.of("-C", checkout.path().toString(), "add", "-A"), workDir, checkout.repository().secretRef());
    runGit(List.of("-C", checkout.path().toString(), "-c", "user.name=ForgeCore", "-c", "user.email=forgecore@local", "commit", "-m", "feat: ForgeCore run " + runId.toString().substring(0, 8)), workDir, checkout.repository().secretRef());
    String commitSha = runGit(List.of("-C", checkout.path().toString(), "rev-parse", "HEAD"), workDir, checkout.repository().secretRef()).trim();
    List<String> changed = runGit(List.of("-C", checkout.path().toString(), "show", "--pretty=format:", "--name-only", "HEAD"), workDir, checkout.repository().secretRef())
        .lines().map(String::trim).filter(line -> !line.isBlank()).distinct().toList();
    boolean pushed = false;
    boolean localUpdated = false;
    String message = "commit created";
    if (shouldPush(checkout.repository())) {
      runGit(List.of("-C", checkout.path().toString(), "push", "-u", "origin", branch), workDir, checkout.repository().secretRef());
      pushed = true;
      message = "pushed";
      if ("local".equalsIgnoreCase(checkout.repository().provider()) && notBlank(checkout.repository().localPath())) {
        localUpdated = localGit.advanceDefaultBranch(Path.of(checkout.repository().localPath()), branch, checkout.repository().defaultBranch());
        if (localUpdated) message = "pushed and updated local repository";
      }
    }
    return new RepositoryFinalize(checkout.repository().id(), checkout.relativePath(), branch, checkout.baseCommit(), commitSha, changed, pushed, localUpdated, message);
  }

  private boolean shouldPush(RepositoryInfo repository) {
    if ("local".equalsIgnoreCase(repository.provider())) return true;
    if (notBlank(repository.secretRef())) return true;
    String url = repository.cloneUrl() == null ? "" : repository.cloneUrl().toLowerCase(Locale.ROOT);
    return url.startsWith("file://") || url.startsWith("local://") || !url.contains("://");
  }

  private String runGit(List<String> args, Path workDir, String secretRef) {
    Path askpass = null;
    Path outputFile = null;
    try {
      List<String> command = new ArrayList<>();
      command.add("git");
      command.addAll(args);
      ProcessBuilder pb = new ProcessBuilder(command);
      if (workDir != null) pb.directory(workDir.toFile());
      pb.redirectErrorStream(true);
      ProcessEnvironment.sanitize(pb);
      pb.environment().put("GIT_TERMINAL_PROMPT", "0");
      String token = secretRef == null || secretRef.isBlank() ? null : secrets.resolve(secretRef);
      if (token != null) {
        askpass = Files.createTempFile("forgecore-git-askpass-", ".sh");
        Files.writeString(askpass, "#!/bin/sh\ncase \"$1\" in *Username*) printf '%s\\n' oauth2;; *) printf '%s\\n' \"$FORGECORE_GIT_TOKEN\";; esac\n", StandardCharsets.UTF_8);
        try { Files.setPosixFilePermissions(askpass, PosixFilePermissions.fromString("rwx------")); } catch (UnsupportedOperationException ignored) {}
        pb.environment().put("GIT_ASKPASS", askpass.toString());
        pb.environment().put("FORGECORE_GIT_TOKEN", token);
      }
      outputFile = Files.createTempFile("forgecore-git-output-", ".log");
      pb.redirectOutput(outputFile.toFile());
      Process process = pb.start();
      boolean finished = process.waitFor(Duration.ofSeconds(120).toMillis(), TimeUnit.MILLISECONDS);
      if (!finished) {
        process.destroyForcibly();
        throw new IllegalStateException("Git command timed out: " + args.getFirst());
      }
      String output = Files.readString(outputFile, StandardCharsets.UTF_8);
      if (process.exitValue() != 0) {
        throw new IllegalStateException("Git command failed (" + String.join(" ", args.subList(0, Math.min(args.size(), 3))) + "): " + redact(output, token));
      }
      return output;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Git command interrupted", ex);
    } catch (IOException ex) {
      throw new IllegalStateException("Cannot execute git", ex);
    } finally {
      try {
        if (askpass != null) Files.deleteIfExists(askpass);
        if (outputFile != null) Files.deleteIfExists(outputFile);
      } catch (IOException ignored) {}
    }
  }

  private boolean branchExists(Path checkout, String branch) {
    try {
      runGit(List.of("-C", checkout.toString(), "rev-parse", "--verify", branch), checkout.getParent(), null);
      return true;
    } catch (RuntimeException ex) {
      return false;
    }
  }

  private String mergeBase(Path checkout, String defaultBranch) {
    try {
      String base = runGit(List.of("-C", checkout.toString(), "merge-base", "HEAD", "origin/" + defaultBranch), checkout.getParent(), null).trim();
      if (notBlank(base)) return base;
    } catch (RuntimeException ignored) {}
    return runGit(List.of("-C", checkout.toString(), "rev-parse", "HEAD"), checkout.getParent(), null).trim();
  }

  private CommandPart runShell(Path workspace, String command, Duration timeout) {
    Path outputFile = null;
    Path commandHome = null;
    long started = System.nanoTime();
    try {
      List<String> argv = sandbox.dockerEnabled()
          ? sandbox.shellCommand(workspace, command)
          : isWindows()
            ? List.of(System.getenv().getOrDefault("ComSpec", "cmd.exe"), "/d", "/s", "/c", command)
            : List.of("/bin/sh", "-lc", command);
      ProcessBuilder pb = new ProcessBuilder(argv);
      if (workspace != null) pb.directory(workspace.toFile());
      pb.redirectErrorStream(true);
      ProcessEnvironment.sanitize(pb);
      if (!sandbox.dockerEnabled()) {
        commandHome = Files.createTempDirectory("forgecore-command-home-");
        Map<String, String> isolated = new LinkedHashMap<>();
        isolated.put("CI", "1");
        isolated.put("HOME", commandHome.toString());
        isolated.put("USERPROFILE", commandHome.toString());
        pb.environment().putAll(isolated);
      } else {
        pb.environment().put("CI", "1");
      }
      outputFile = Files.createTempFile("forgecore-command-", ".log");
      pb.redirectOutput(outputFile.toFile());
      Process process = pb.start();
      boolean finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
      if (!finished) {
        process.destroyForcibly();
        String output = Files.exists(outputFile) ? Files.readString(outputFile, StandardCharsets.UTF_8) : "";
        return new CommandPart(command, 124, true, true, truncate(output), (System.nanoTime() - started) / 1_000_000L);
      }
      String output = Files.readString(outputFile, StandardCharsets.UTF_8);
      return new CommandPart(command, process.exitValue(), process.exitValue() == 0, false, truncate(output), (System.nanoTime() - started) / 1_000_000L);
    } catch (IOException ex) {
      return new CommandPart(command, 127, false, false, ex.getMessage(), (System.nanoTime() - started) / 1_000_000L);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      return new CommandPart(command, 130, false, false, "Command interrupted", (System.nanoTime() - started) / 1_000_000L);
    } finally {
      if (outputFile != null) {
        try { Files.deleteIfExists(outputFile); } catch (IOException ignored) {}
      }
      if (commandHome != null) deleteTree(commandHome);
    }
  }

  private static void deleteTree(Path root) {
    if (root == null || !Files.exists(root)) return;
    try (var paths = Files.walk(root)) {
      paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
        try { Files.deleteIfExists(path); } catch (IOException ignored) {}
      });
    } catch (IOException ignored) {}
  }

  private List<RepositoryInfo> selectRepositories(List<RepositoryInfo> linked, List<UUID> selected) {
    if (linked.isEmpty()) return List.of();
    if (selected == null || selected.isEmpty()) return List.of(linked.getFirst());
    Map<UUID, RepositoryInfo> byId = linked.stream().collect(Collectors.toMap(RepositoryInfo::id, item -> item));
    List<RepositoryInfo> result = new ArrayList<>();
    for (UUID id : selected.stream().filter(Objects::nonNull).distinct().toList()) {
      RepositoryInfo repository = byId.get(id);
      if (repository == null) throw new IllegalArgumentException("Selected repository does not belong to project: " + id);
      result.add(repository);
    }
    return result;
  }

  private String markerBaseCommit(RunMarker marker, UUID repositoryId) {
    if (marker == null || marker.repositories() == null) return "";
    return marker.repositories().stream().filter(item -> repositoryId.equals(item.repositoryId())).map(MarkerRepository::baseCommit).findFirst().orElse("");
  }

  private RunMarker readMarker(Path path) {
    if (!Files.exists(path)) return null;
    try {
      return markerJson.readValue(path.toFile(), RunMarker.class);
    } catch (Exception ex) {
      return null;
    }
  }

  private void writeMarker(Path path, RunMarker marker) {
    try {
      markerJson.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), marker);
    } catch (IOException ignored) {}
  }

  private static String redact(String value, String token) {
    if (value == null) return "";
    String redacted = token == null ? value : value.replace(token, "[REDACTED]");
    return redacted.substring(0, Math.min(4000, redacted.length()));
  }

  private static String truncate(String value) {
    if (value == null) return "";
    return value.length() > 12000 ? value.substring(value.length() - 12000) : value;
  }

  private static boolean notBlank(String value) { return value != null && !value.isBlank(); }
  private static boolean isWindows() { return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win"); }

  private record RunMarker(String branch, List<MarkerRepository> repositories) {}
  private record MarkerRepository(UUID repositoryId, String baseCommit, String relativePath) {}
  public record RepositoryInfo(UUID id, String provider, String cloneUrl, String defaultBranch, String secretRef, String localPath) {}
  public record RepoCheckout(RepositoryInfo repository, Path path, String branch, String baseCommit, String relativePath) {}
  public record WorkspaceContext(Path workspace, List<RepoCheckout> repositories) {}
  public record RepositoryFinalize(UUID repositoryId, String path, String sourceBranch, String baseCommit, String commitSha, List<String> changedFiles, boolean pushed, boolean localUpdated, String message) {}
  public record FinalizeResult(String sourceBranch, String baseCommit, String commitSha, List<String> changedFiles, boolean pushed, String message, List<RepositoryFinalize> repositories) {}
  public record CommandPart(String command, int exitCode, boolean success, boolean timedOut, String output, long durationMs) {}
  public record CommandResult(boolean success, int exitCode, boolean timedOut, String output, long durationMs, List<CommandPart> parts) {}
}

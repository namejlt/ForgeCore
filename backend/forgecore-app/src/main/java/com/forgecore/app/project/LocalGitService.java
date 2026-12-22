package com.forgecore.app.project;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Service;

@Service
public class LocalGitService {
  public InitResult ensureRepository(Path path, String defaultBranch, String projectName, boolean initialize) {
    Path target = path.toAbsolutePath().normalize();
    String branch = defaultBranch == null || defaultBranch.isBlank() ? "main" : defaultBranch.trim();
    try {
      if (Files.exists(target) && !Files.isDirectory(target)) throw new IllegalArgumentException("Local Git path is not a directory: " + target);
      if (!Files.exists(target)) {
        if (!initialize) throw new IllegalArgumentException("Local Git path does not exist: " + target);
        Files.createDirectories(target);
      }
      boolean hasGit = Files.exists(target.resolve(".git"));
      if (!hasGit) {
        if (!initialize) throw new IllegalArgumentException("Local directory is not a Git repository: " + target);
        runGit(target, List.of("init", "-b", branch));
      } else {
        String current = currentBranch(target);
        if (!current.isBlank()) branch = current;
      }
      boolean empty = !hasHead(target);
      if (!hasGit && initialize) {
        Path readme = target.resolve("README.md");
        if (!Files.exists(readme)) Files.writeString(readme, "# " + (projectName == null || projectName.isBlank() ? target.getFileName() : projectName) + "\n\nLocal Git project initialized by ForgeCore.\n", StandardCharsets.UTF_8);
        Path ignore = target.resolve(".gitignore");
        if (!Files.exists(ignore)) Files.writeString(ignore, "node_modules/\ndist/\ntarget/\n.forgecore-data/\n*.log\n.env\n.env.local\n", StandardCharsets.UTF_8);
      }
      if (empty) {
        runGit(target, List.of("add", "-A"));
        runGit(target, List.of("-c", "user.name=ForgeCore", "-c", "user.email=forgecore@local", "commit", "--allow-empty", "-m", "chore: initialize local project"));
      }
      return new InitResult(target, branch, hasGit ? "existing local Git repository" : "initialized local Git repository");
    } catch (IOException ex) {
      throw new IllegalStateException("Cannot prepare local Git repository", ex);
    }
  }

  public CheckResult check(Path path) {
    Path target = path.toAbsolutePath().normalize();
    if (!Files.isDirectory(target)) return new CheckResult(false, "Local Git path does not exist: " + target);
    try {
      String inside = runGit(target, List.of("rev-parse", "--is-inside-work-tree")).trim();
      if (!"true".equalsIgnoreCase(inside)) return new CheckResult(false, "Directory is not a Git working tree: " + target);
      String branch = currentBranch(target);
      return new CheckResult(true, "Local Git repository is ready on branch " + (branch.isBlank() ? "HEAD" : branch));
    } catch (RuntimeException ex) {
      return new CheckResult(false, ex.getMessage());
    }
  }

  public boolean advanceDefaultBranch(Path path, String runBranch, String defaultBranch) {
    if (path == null || runBranch == null || runBranch.isBlank()) return false;
    Path target = path.toAbsolutePath().normalize();
    if (!Files.isDirectory(target) || !Files.exists(target.resolve(".git"))) return false;
    String targetBranch = defaultBranch == null || defaultBranch.isBlank() ? "main" : defaultBranch;
    try {
      if (!targetBranch.equals(currentBranch(target))) return false;
      if (!runGit(target, List.of("status", "--porcelain")).isBlank()) return false;
      runGit(target, List.of("merge", "--ff-only", runBranch));
      return true;
    } catch (RuntimeException ignored) {
      return false;
    }
  }

  private String currentBranch(Path target) {
    try {
      return runGit(target, List.of("symbolic-ref", "--short", "HEAD")).trim();
    } catch (RuntimeException ex) {
      return "";
    }
  }

  private boolean hasHead(Path target) {
    try {
      runGit(target, List.of("rev-parse", "--verify", "HEAD"));
      return true;
    } catch (RuntimeException ex) {
      return false;
    }
  }

  private String runGit(Path directory, List<String> args) {
    Path outputFile = null;
    try {
      List<String> command = new ArrayList<>();
      command.add("git");
      command.addAll(args);
      ProcessBuilder builder = new ProcessBuilder(command);
      builder.directory(directory.toFile());
      builder.redirectErrorStream(true);
      builder.environment().put("GIT_TERMINAL_PROMPT", "0");
      outputFile = Files.createTempFile("forgecore-local-git-", ".log");
      builder.redirectOutput(outputFile.toFile());
      Process process = builder.start();
      if (!process.waitFor(Duration.ofSeconds(120).toMillis(), TimeUnit.MILLISECONDS)) {
        process.destroyForcibly();
        throw new IllegalStateException("Local Git command timed out: " + String.join(" ", args.subList(0, Math.min(args.size(), 3))));
      }
      String output = Files.readString(outputFile, StandardCharsets.UTF_8);
      if (process.exitValue() != 0) {
        String clipped = output.length() > 2000 ? output.substring(0, 2000) : output;
        throw new IllegalStateException("Local Git command failed: " + clipped.trim());
      }
      return output;
    } catch (IOException ex) {
      throw new IllegalStateException("Cannot execute git", ex);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Local Git command interrupted", ex);
    } finally {
      if (outputFile != null) {
        try { Files.deleteIfExists(outputFile); } catch (IOException ignored) {}
      }
    }
  }

  public record InitResult(Path path, String branch, String message) {}
  public record CheckResult(boolean reachable, String message) {}
}

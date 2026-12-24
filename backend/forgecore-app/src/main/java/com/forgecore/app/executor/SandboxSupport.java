package com.forgecore.app.executor;

import com.forgecore.runner.PreparedCommand;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class SandboxSupport {
  private static final String CONTAINER_WORKSPACE = "/workspace";
  private static final String CONTAINER_HOME = "/home/forgecore";
  private static final Set<String> HOST_ONLY_ENV = Set.of(
      "PATH", "SYSTEMROOT", "WINDIR", "COMSPEC", "PATHEXT", "TEMP", "TMP", "TMPDIR",
      "USERPROFILE", "HOMEDRIVE", "HOMEPATH", "SHELL", "OS", "NUMBER_OF_PROCESSORS", "PROCESSOR_ARCHITECTURE");
  private final String mode;
  private final String image;
  private final String user;
  private final String memory;
  private final String cpus;
  private final int pidsLimit;
  private final String shellNetwork;

  public SandboxSupport(
      @Value("${forgecore.executor.sandbox-mode:process}") String mode,
      @Value("${forgecore.executor.sandbox-image:}") String image,
      @Value("${forgecore.executor.sandbox-user:}") String user,
      @Value("${forgecore.executor.sandbox-memory:4g}") String memory,
      @Value("${forgecore.executor.sandbox-cpus:2}") String cpus,
      @Value("${forgecore.executor.sandbox-pids-limit:512}") int pidsLimit,
      @Value("${forgecore.executor.sandbox-shell-network:none}") String shellNetwork) {
    this.mode = mode == null ? "process" : mode.trim().toLowerCase(Locale.ROOT);
    this.image = image == null ? "" : image.trim();
    this.user = user == null ? "" : user.trim();
    this.memory = memory == null ? "4g" : memory.trim();
    this.cpus = cpus == null ? "2" : cpus.trim();
    this.pidsLimit = Math.max(32, pidsLimit);
    this.shellNetwork = shellNetwork == null || shellNetwork.isBlank() ? "none" : shellNetwork.trim();
    if (!Set.of("process", "docker").contains(this.mode)) throw new IllegalArgumentException("Unsupported forgecore.executor.sandbox-mode: " + mode);
    if ("docker".equals(this.mode) && this.image.isBlank()) throw new IllegalStateException("forgecore.executor.sandbox-image is required when sandbox-mode=docker");
  }

  public static SandboxSupport disabled() {
    return new SandboxSupport("process", "", "", "4g", "2", 512, "none");
  }

  public boolean dockerEnabled() { return "docker".equals(mode); }
  public String mode() { return mode; }
  public String shellNetwork() { return shellNetwork; }

  public PreparedCommand wrapCli(PreparedCommand original, Path workspace, Path privateHome, String containerBinary, boolean networkAccess) {
    if (!dockerEnabled()) return original;
    if (workspace == null || privateHome == null) throw new IllegalStateException("Sandboxed CLI requires workspace and private home paths");
    Path hostWorkspace = workspace.toAbsolutePath().normalize();
    Path hostHome = privateHome.toAbsolutePath().normalize();
    List<String> containerEnv = new ArrayList<>();
    Map<String, String> env = new LinkedHashMap<>();
    env.put("HOME", CONTAINER_HOME);
    env.put("GIT_TERMINAL_PROMPT", "0");
    for (Map.Entry<String, String> entry : original.environment().entrySet()) {
      String key = entry.getKey();
      if (key == null || HOST_ONLY_ENV.contains(key.toUpperCase(Locale.ROOT))) continue;
      if (key.equalsIgnoreCase("HOME") || key.equalsIgnoreCase("USERPROFILE")) continue;
      String mapped = mapPathValue(entry.getValue(), hostWorkspace, hostHome);
      env.put(key, mapped);
      if (!containerEnv.contains(key)) containerEnv.add(key);
    }
    List<String> sourceArgv = stripHostWrapper(original.argv());
    List<String> mappedArgv = new ArrayList<>();
    if (sourceArgv.isEmpty()) throw new IllegalArgumentException("Sandboxed command is empty");
    mappedArgv.add(containerBinary);
    for (int i = 1; i < sourceArgv.size(); i++) mappedArgv.add(mapPathValue(sourceArgv.get(i), hostWorkspace, hostHome));
    List<String> docker = baseDockerCommand(hostWorkspace, hostHome, networkAccess ? "bridge" : "none");
    for (String key : containerEnv) {
      docker.add("--env");
      docker.add(key);
    }
    docker.add(image);
    docker.addAll(mappedArgv);
    return new PreparedCommand(List.copyOf(docker), Map.copyOf(env), original.workingDirectory(), original.privateHome(), original.stdin());
  }

  public List<String> shellCommand(Path workspace, String script) {
    if (!dockerEnabled()) throw new IllegalStateException("Docker sandbox is not enabled");
    Path hostWorkspace = workspace.toAbsolutePath().normalize();
    List<String> docker = baseDockerCommand(hostWorkspace, null, shellNetwork);
    docker.add("--env");
    docker.add("CI=1");
    docker.add("--env");
    docker.add("HOME=" + CONTAINER_HOME);
    docker.add(image);
    docker.add("/bin/sh");
    docker.add("-lc");
    docker.add(script);
    return docker;
  }

  private List<String> baseDockerCommand(Path hostWorkspace, Path hostHome, String network) {
    List<String> cmd = new ArrayList<>();
    cmd.add("docker");
    cmd.add("run");
    cmd.add("--rm");
    cmd.add("--init");
    cmd.add("--read-only");
    cmd.add("--cap-drop=ALL");
    cmd.add("--security-opt=no-new-privileges");
    cmd.add("--pids-limit=" + pidsLimit);
    cmd.add("--cpus=" + cpus);
    cmd.add("--memory=" + memory);
    cmd.add("--tmpfs");
    cmd.add("/tmp:rw,noexec,nosuid,size=256m");
    cmd.add("--network");
    cmd.add(network == null || network.isBlank() ? "none" : network);
    if (!user.isBlank()) {
      cmd.add("--user");
      cmd.add(user);
    }
    cmd.add("--volume");
    cmd.add(hostWorkspace + ":" + CONTAINER_WORKSPACE);
    if (hostHome != null) {
      cmd.add("--volume");
      cmd.add(hostHome + ":" + CONTAINER_HOME);
    }
    cmd.add("--workdir");
    cmd.add(CONTAINER_WORKSPACE);
    return cmd;
  }

  private static List<String> stripHostWrapper(List<String> argv) {
    if (argv == null || argv.isEmpty()) return List.of();
    String first = String.valueOf(argv.getFirst()).toLowerCase(Locale.ROOT);
    if (first.endsWith("cmd.exe") || first.endsWith("cmd")) {
      int marker = -1;
      for (int i = 1; i < argv.size(); i++) {
        if ("/c".equalsIgnoreCase(argv.get(i))) { marker = i + 1; break; }
      }
      if (marker > 0 && marker < argv.size()) return new ArrayList<>(argv.subList(marker, argv.size()));
    }
    return new ArrayList<>(argv);
  }

  private static String mapPathValue(String value, Path workspace, Path home) {
    if (value == null) return null;
    String normalized = value.replace('\\', '/');
    String ws = workspace.toString().replace('\\', '/');
    String hp = home == null ? null : home.toString().replace('\\', '/');
    if (hp != null && (normalized.equals(hp) || normalized.startsWith(hp + "/"))) {
      return CONTAINER_HOME + normalized.substring(hp.length());
    }
    if (normalized.equals(ws) || normalized.startsWith(ws + "/")) {
      return CONTAINER_WORKSPACE + normalized.substring(ws.length());
    }
    return value;
  }
}

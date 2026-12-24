package com.forgecore.app.executor;

import static org.assertj.core.api.Assertions.assertThat;

import com.forgecore.runner.PreparedCommand;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SandboxSupportTest {
  @Test void wrapsCliCommandInHardenedDockerSandboxAndMapsPaths() {
    SandboxSupport sandbox = new SandboxSupport("docker", "forgecore/runner:test", "65532:65532", "2g", "2", 256, "none");
    Path root = Path.of(System.getProperty("java.io.tmpdir")).resolve("sandbox-test").toAbsolutePath();
    Path workspace = root.resolve("workspace");
    Path home = root.resolve("home");
    PreparedCommand original = new PreparedCommand(
        List.of("cmd.exe", "/d", "/s", "/c", "dsh", "--patch", home.resolve(".dsh/forgecore-model.json").toString(), "-"),
        Map.of("DSH_HOME", home.resolve(".dsh").toString(), "FORGECORE_DEEPSEEK_API_KEY", "model-secret", "PATH", "/host/bin"),
        workspace,
        null,
        "prompt");
    PreparedCommand wrapped = sandbox.wrapCli(original, workspace, home, "dsh", false);
    assertThat(wrapped.argv()).contains("docker", "run", "--rm", "--read-only", "--cap-drop=ALL", "--security-opt=no-new-privileges");
    assertThat(wrapped.argv()).containsSubsequence("--network", "none");
    assertThat(wrapped.argv()).containsSubsequence("--volume", workspace.toString() + ":/workspace");
    assertThat(wrapped.argv()).containsSubsequence("--volume", home.toString() + ":/home/forgecore");
    assertThat(wrapped.argv()).containsSubsequence("forgecore/runner:test", "dsh", "--patch", "/home/forgecore/.dsh/forgecore-model.json", "-");
    assertThat(wrapped.environment()).containsEntry("DSH_HOME", "/home/forgecore/.dsh");
    assertThat(wrapped.environment()).containsEntry("FORGECORE_DEEPSEEK_API_KEY", "model-secret");
    assertThat(wrapped.environment()).doesNotContainKey("PATH");
    assertThat(wrapped.argv()).noneMatch(argument -> argument.contains("model-secret"));
  }

  @Test void shellCommandsUseTheSameContainerIsolation() {
    SandboxSupport sandbox = new SandboxSupport("docker", "forgecore/base:test", "", "1g", "1", 128, "none");
    Path workspace = Path.of(System.getProperty("java.io.tmpdir")).resolve("sandbox-shell").toAbsolutePath();
    List<String> command = sandbox.shellCommand(workspace, "npm test");
    assertThat(command).contains("--read-only", "--cap-drop=ALL", "--pids-limit=128");
    assertThat(command).containsSubsequence("--network", "none");
    assertThat(command).containsSubsequence("forgecore/base:test", "/bin/sh", "-lc", "npm test");
  }
}


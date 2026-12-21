package com.forgecore.runner;
import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
class CliProcessRunnerTest {
  @Test void streamsStructuredEventsFromChildProcess() throws Exception {
    String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    var command = new PreparedCommand(List.of(java, "-cp", System.getProperty("java.class.path"), FixtureMain.class.getName()), Map.of(), Path.of("."), null);
    var events = new ArrayList<CliEvent>();
    var result = new CliProcessRunner().run(command, null, Duration.ofSeconds(10), new CodexCliProvider(new ObjectMapper()), events::add);
    assertThat(result.exitCode()).isZero();
    assertThat(events).extracting(CliEvent::type).contains(CliEventType.SESSION, CliEventType.MESSAGE);
  }
  @Test void terminatesTimedOutProcess() throws Exception {
    String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    var command = new PreparedCommand(List.of(java, "-cp", System.getProperty("java.class.path"), FixtureMain.class.getName(), "sleep"), Map.of(), Path.of("."), null);
    var result = new CliProcessRunner().run(command, null, Duration.ofMillis(150), new CodexCliProvider(new ObjectMapper()), e -> {});
    assertThat(result.timedOut()).isTrue();
    assertThat(result.exitCode()).isEqualTo(124);
  }
}

package com.forgecore.runner;
import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
class CliResultCollectorTest {
 @Test void treatsDeepSeekFinalErrorAsFailureEvenWhenProcessExitsZero() {
 ProcessResult process = new ProcessResult(0, false, "", 100);
 List<CliEvent> events = List.of(new CliEvent(CliEventType.ERROR, "MISSING_CREDENTIAL: no API key", Map.of()));
 RunnerResult result = CliResultCollector.collect(process, events, null, DeepSeekHarnessCliProvider.KIND);
 assertThat(result.exitCode()).isEqualTo(1);
 assertThat(result.stderr()).contains("MISSING_CREDENTIAL");
 }
 @Test void aggregatesDeepSeekUsageAndPrefersFinalText() {
 ProcessResult process = new ProcessResult(0, false, "", 100);
 List<CliEvent> events = List.of(
 new CliEvent(CliEventType.SESSION, "session-1", Map.of()),
 new CliEvent(CliEventType.USAGE, "step_end", Map.of("normalizedUsage", Map.of("input_tokens", 10L, "output_tokens", 5L))),
 new CliEvent(CliEventType.USAGE, "step_end", Map.of("normalizedUsage", Map.of("input_tokens", 2L, "output_tokens", 3L))),
 new CliEvent(CliEventType.MESSAGE, "partial", Map.of()),
 new CliEvent(CliEventType.COMPLETED, "{\"ok\":true}", Map.of("sessionId", "session-1")));
 RunnerResult result = CliResultCollector.collect(process, events, null, DeepSeekHarnessCliProvider.KIND);
 assertThat(result.exitCode()).isZero();
 assertThat(result.sessionId()).isEqualTo("session-1");
 assertThat(result.summary()).isEqualTo("{\"ok\":true}");
 assertThat(result.usage()).containsEntry("input_tokens", 12L).containsEntry("output_tokens", 8L);
 }
}

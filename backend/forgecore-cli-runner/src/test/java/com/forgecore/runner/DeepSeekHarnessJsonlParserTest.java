package com.forgecore.runner;
import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
class DeepSeekHarnessJsonlParserTest {
 private final DeepSeekHarnessJsonlParser parser = new DeepSeekHarnessJsonlParser(new ObjectMapper());
 @Test void mapsSessionTextUsageAndFinalEvents() {
 assertThat(parser.parse("{\"type\":\"session\",\"sessionId\":\"s1\"}").type()).isEqualTo(CliEventType.SESSION);
 assertThat(parser.parse("{\"type\":\"text\",\"text\":\"hello\"}").message()).isEqualTo("hello");
 CliEvent usageEvent = parser.parse("{\"type\":\"status\",\"phase\":\"step_end\",\"step\":1,\"usage\":{\"inputTokens\":479,\"outputTokens\":44,\"totalTokens\":6667,\"cacheReadTokens\":6144}}");
 assertThat(usageEvent.type()).isEqualTo(CliEventType.USAGE);
 Map<?,?> usage = (Map<?,?>) usageEvent.data().get("normalizedUsage");
 assertThat(usage.get("input_tokens")).isEqualTo(479L); assertThat(usage.get("output_tokens")).isEqualTo(44L); assertThat(usage.get("total_tokens")).isEqualTo(6667L); assertThat(usage.get("cache_read_tokens")).isEqualTo(6144L);
 CliEvent completed = parser.parse("{\"type\":\"final\",\"sessionId\":\"s1\",\"reason\":{\"kind\":\"completed\"},\"text\":\"OK\"}");
 assertThat(completed.type()).isEqualTo(CliEventType.COMPLETED);
 assertThat(completed.message()).isEqualTo("OK");
 }
 @Test void mapsFinalErrorWithCredentialCode() {
 CliEvent event = parser.parse("{\"type\":\"final\",\"sessionId\":\"s1\",\"reason\":{\"kind\":\"error\",\"error\":{\"code\":\"MISSING_CREDENTIAL\",\"message\":\"no API key\"}},\"text\":\"\"}");
 assertThat(event.type()).isEqualTo(CliEventType.ERROR);
 assertThat(event.message()).contains("MISSING_CREDENTIAL").contains("no API key");
 }
 @Test void rejectsMalformedJson() {
 assertThat(parser.parse("not-json").type()).isEqualTo(CliEventType.ERROR);
 }
}

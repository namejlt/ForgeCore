package com.forgecore.runner;
import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
class CodexJsonlParserTest {
  private final CodexJsonlParser parser = new CodexJsonlParser(new ObjectMapper());
  @Test void mapsCoreCodexEvents() {
    assertThat(parser.parse("{\"type\":\"thread.started\",\"thread_id\":\"s1\"}").type()).isEqualTo(CliEventType.SESSION);
    assertThat(parser.parse("{\"type\":\"response.output_text.delta\",\"delta\":\"hello\"}").message()).isEqualTo("hello");
    assertThat(parser.parse("{\"type\":\"response.output_item.done\",\"item\":{\"type\":\"function_call\",\"name\":\"shell\"}}").type()).isEqualTo(CliEventType.TOOL_CALL);
    assertThat(parser.parse("{\"type\":\"turn.completed\",\"usage\":{\"input_tokens\":10}}").type()).isEqualTo(CliEventType.COMPLETED);
    assertThat(parser.parse("not-json").type()).isEqualTo(CliEventType.ERROR);
  }
}

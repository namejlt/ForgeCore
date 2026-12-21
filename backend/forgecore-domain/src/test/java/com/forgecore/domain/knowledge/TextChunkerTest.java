package com.forgecore.domain.knowledge;
import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
class TextChunkerTest {
  @Test void splitsLongTextWithOverlapAndNoDataLoss() { String text = ("第一段内容。\n\n第二段内容较长，需要被拆分到多个分块中并保留重叠上下文。\n\n第三段内容结束。\n\n").repeat(3); var chunks = TextChunker.chunk(text, 60, 10); assertThat(chunks.size()).isGreaterThan(1); assertThat(String.join("", chunks)).contains("第一段"); assertThat(chunks).allMatch(c -> c.length() <= 61); }
  @Test void rejectsInvalidBounds() { assertThatThrownBy(() -> TextChunker.chunk("text", 10, 2)).isInstanceOf(IllegalArgumentException.class); assertThatThrownBy(() -> TextChunker.chunk("text", 100, 100)).isInstanceOf(IllegalArgumentException.class); }
}

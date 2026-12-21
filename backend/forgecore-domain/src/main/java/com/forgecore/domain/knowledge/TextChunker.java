package com.forgecore.domain.knowledge;
import java.util.ArrayList;
import java.util.List;
public final class TextChunker {
  private TextChunker() {}
  public static List<String> chunk(String text, int maxChars, int overlap) {
    if (text == null || text.isBlank()) return List.of(); if (maxChars < 50) throw new IllegalArgumentException("maxChars must be at least 50");
    if (overlap < 0 || overlap >= maxChars) throw new IllegalArgumentException("overlap must be between 0 and maxChars");
    String normalized = text.replace("\r\n", "\n").replace('\r', '\n').strip(); List<String> chunks = new ArrayList<>(); int start = 0;
    while (start < normalized.length()) {
      int end = Math.min(start + maxChars, normalized.length());
      if (end < normalized.length()) { int boundary = Math.max(normalized.lastIndexOf("\n\n", end), Math.max(normalized.lastIndexOf('\n', end), normalized.lastIndexOf('。', end))); if (boundary > start + maxChars / 2) end = boundary + 1; }
      String chunk = normalized.substring(start, end).strip(); if (!chunk.isEmpty()) chunks.add(chunk); if (end >= normalized.length()) break; start = Math.max(start + 1, end - overlap);
    }
    return List.copyOf(chunks);
  }
}

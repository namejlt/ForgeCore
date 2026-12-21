package com.forgecore.runner;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
public final class CodexJsonlParser {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private final ObjectMapper mapper;
  public CodexJsonlParser(ObjectMapper mapper) { this.mapper = mapper; }
  public CliEvent parse(String line) {
    if (line == null || line.isBlank()) return new CliEvent(CliEventType.UNKNOWN, "", Map.of());
    try {
      Map<String,Object> json = mapper.readValue(line, MAP);
      String type = firstText(json, "type", "event");
      String subtype = firstText(json, "subtype", "name");
      Map<String,Object> data = new LinkedHashMap<>(json);
      String itemType = "";
      if (json.get("item") instanceof Map<?,?> item && item.get("type") != null) itemType = String.valueOf(item.get("type"));
      if (Set.of("thread.started","session.created","session.configured").contains(type)) return new CliEvent(CliEventType.SESSION, text(json, "thread_id", "session_id", "id"), data);
      if (type.contains("output_text") || type.equals("message") || type.equals("assistant_message") || itemType.contains("message")) return new CliEvent(CliEventType.MESSAGE, text(json, "text", "delta", "content", "item"), data);
      if (type.contains("function_call") || type.contains("mcp_call") || type.equals("tool_call") || itemType.contains("function_call") || itemType.contains("mcp_call")) return new CliEvent(CliEventType.TOOL_CALL, text(json, "name", "id", "item"), data);
      if (type.contains("function_call_output") || type.contains("mcp_call_output") || type.equals("tool_result")) return new CliEvent(CliEventType.TOOL_RESULT, text(json, "output", "id"), data);
      if (type.equals("turn.completed") || type.equals("response.completed") || subtype.equals("success")) return new CliEvent(CliEventType.COMPLETED, "completed", data);
      if (type.equals("error") || type.equals("turn.failed") || type.equals("response.failed")) return new CliEvent(CliEventType.ERROR, text(json, "message", "error"), data);
      return new CliEvent(CliEventType.UNKNOWN, type, data);
    } catch (Exception ex) {
      return new CliEvent(CliEventType.ERROR, "Invalid Codex JSONL: " + ex.getMessage(), Map.of("raw", line));
    }
  }
  private static String firstText(Map<String,Object> map, String... keys) { for (String key : keys) if (map.get(key) instanceof String s && !s.isBlank()) return s; return ""; }
  @SuppressWarnings("unchecked")
  private static String text(Map<String,Object> map, String... keys) {
    for (String key : keys) {
      Object value = map.get(key);
      if (value instanceof String s) return s;
      if (value instanceof Map<?,?> nested) { String nestedValue = text((Map<String,Object>) nested, "text", "message", "content", "id", "name", "output"); if (!nestedValue.isBlank()) return nestedValue; }
    }
    return "";
  }
}

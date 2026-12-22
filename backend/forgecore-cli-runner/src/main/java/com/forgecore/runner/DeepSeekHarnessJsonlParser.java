package com.forgecore.runner;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
public final class DeepSeekHarnessJsonlParser {
 private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
 private final ObjectMapper mapper;
 public DeepSeekHarnessJsonlParser(ObjectMapper mapper) { this.mapper = mapper; }
 public CliEvent parse(String line) {
 if (line == null || line.isBlank()) return new CliEvent(CliEventType.UNKNOWN, "", Map.of());
 try {
 Map<String,Object> raw = mapper.readValue(line, MAP);
 Map<String,Object> data = new LinkedHashMap<>(raw);
 String type = text(raw, "type");
 if ("session".equals(type)) return new CliEvent(CliEventType.SESSION, text(raw, "sessionId", "session_id"), data);
 if ("text".equals(type)) return new CliEvent(CliEventType.MESSAGE, text(raw, "text"), data);
 if ("thinking".equals(type)) return new CliEvent(CliEventType.UNKNOWN, "thinking", data);
 if ("tool_call".equals(type)) return new CliEvent(CliEventType.TOOL_CALL, text(raw, "tool", "name", "callId"), data);
 if ("tool_result".equals(type)) return new CliEvent(CliEventType.TOOL_RESULT, text(raw, "result", "callId"), data);
 if ("error".equals(type)) return new CliEvent(CliEventType.ERROR, errorText(raw), data);
 if ("status".equals(type)) {
 String phase = text(raw, "phase");
 if ("step_end".equals(phase) && raw.get("usage") instanceof Map<?,?> usage) {
 data.put("normalizedUsage", normalizeUsage(usage));
 return new CliEvent(CliEventType.USAGE, phase, data);
 }
 return new CliEvent(CliEventType.UNKNOWN, phase, data);
 }
 if ("final".equals(type)) {
 String session = text(raw, "sessionId", "session_id");
 if (!session.isBlank()) data.put("sessionId", session);
 Map<String,Object> reason = map(raw.get("reason"));
 String kind = text(reason, "kind");
 if (kind.isBlank() || "completed".equals(kind)) return new CliEvent(CliEventType.COMPLETED, text(raw, "text"), data);
 String message = errorMessage(reason, kind);
 if (message.isBlank()) message = text(raw, "text");
 if (message.isBlank()) message = "DeepSeek Harness run failed: " + kind;
 return new CliEvent(CliEventType.ERROR, message, data);
 }
 return new CliEvent(CliEventType.UNKNOWN, type, data);
 } catch (Exception ex) {
 return new CliEvent(CliEventType.ERROR, "Invalid DeepSeek Harness JSONL: " + ex.getMessage(), Map.of("raw", line));
 }
 }
 public static Map<String,Object> normalizeUsage(Map<?,?> usage) {
 Map<String,Object> normalized = new LinkedHashMap<>();
 putNumber(normalized, "input_tokens", usage.get("inputTokens"));
 putNumber(normalized, "output_tokens", usage.get("outputTokens"));
 putNumber(normalized, "total_tokens", usage.get("totalTokens"));
 putNumber(normalized, "cache_read_tokens", usage.get("cacheReadTokens"));
 putNumber(normalized, "cache_write_tokens", usage.get("cacheWriteTokens"));
 putNumber(normalized, "reasoning_tokens", usage.get("reasoningTokens"));
 if (!normalized.containsKey("total_tokens") && (normalized.get("input_tokens") != null || normalized.get("output_tokens") != null)) {
 normalized.put("total_tokens", longValue(normalized.get("input_tokens")) + longValue(normalized.get("output_tokens")));
 }
 return normalized;
 }
 private static void putNumber(Map<String,Object> target, String key, Object value) {
 if (value instanceof Number number) target.put(key, number.longValue());
 else if (value != null) {
 try { target.put(key, Long.parseLong(String.valueOf(value))); } catch (Exception ignored) {}
 }
 }
 private static long longValue(Object value) { return value instanceof Number number ? number.longValue() : 0L; }
 @SuppressWarnings("unchecked")
 private static Map<String,Object> map(Object value) { return value instanceof Map<?,?> nested ? new LinkedHashMap<>((Map<String,Object>) nested) : Map.of(); }
 private static String errorText(Map<String,Object> raw) {
 Object error = raw.get("error");
 if (error instanceof Map<?,?> nested) {
 String message = textFromMap(nested, "message", "detail");
 String code = textFromMap(nested, "code");
 if (!code.isBlank() && !message.isBlank()) return code + ": " + message;
 if (!message.isBlank()) return message;
 if (!code.isBlank()) return code;
 }
 return text(raw, "message", "error");
 }
 private static String errorMessage(Map<String,Object> reason, String kind) {
 Object error = reason.get("error");
 if (error instanceof Map<?,?> nested) {
 String message = textFromMap(nested, "message", "detail");
 String code = textFromMap(nested, "code");
 if (!code.isBlank() && !message.isBlank()) return code + ": " + message;
 if (!message.isBlank()) return message;
 if (!code.isBlank()) return code;
 }
 String direct = text(reason, "message", "error");
 return direct.isBlank() ? kind : direct;
 }
 private static String textFromMap(Map<?,?> map, String... keys) {
 for (String key : keys) {
 Object value = map.get(key);
 if (value instanceof String valueText && !valueText.isBlank()) return valueText;
 }
 return "";
 }
 private static String text(Map<String,Object> map, String... keys) {
 for (String key : keys) {
 Object value = map.get(key);
 if (value instanceof String stringValue) return stringValue;
 }
 return "";
 }
}

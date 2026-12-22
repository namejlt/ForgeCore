package com.forgecore.runner;
import java.util.*;
public final class CliResultCollector {
 private CliResultCollector() {}
 public static RunnerResult collect(ProcessResult process, List<CliEvent> events, String fallbackSessionId, String providerKind) {
 boolean deepSeek = DeepSeekHarnessCliProvider.KIND.equals(providerKind);
 String session = fallbackSessionId;
 String finalText = "";
 String lastMessage = "";
 boolean completed = false;
 CliEvent lastTerminal = null;
 List<String> errors = new ArrayList<>();
 for (CliEvent event : events) {
 if (event == null) continue;
 if (event.type() == CliEventType.SESSION && !blank(event.message())) session = event.message();
 if (event.type() == CliEventType.MESSAGE && !blank(event.message())) lastMessage = event.message();
 if (event.type() == CliEventType.COMPLETED) { completed = true; lastTerminal = event; if (!blank(event.message())) finalText = event.message(); }
 if (event.type() == CliEventType.ERROR) { lastTerminal = event; if (!blank(event.message())) errors.add(event.message()); }
 }
 if (blank(session)) {
 for (CliEvent event : events) {
 if (event == null) continue;
 Object value = event.data().get("sessionId");
 if (value instanceof String text && !text.isBlank()) { session = text; break; }
 }
 }
 String summary = deepSeek && !blank(finalText) ? finalText : lastMessage;
 Map<String,Object> usage = deepSeek ? deepSeekUsage(events) : codexUsage(events);
 int exitCode = process.exitCode();
 if (deepSeek && exitCode == 0 && (!completed || (lastTerminal != null && lastTerminal.type() == CliEventType.ERROR))) exitCode = 1;
 LinkedHashSet<String> errorMessages = new LinkedHashSet<>();
 if (!blank(process.stderr())) errorMessages.add(process.stderr().trim());
 for (String error : errors) if (!blank(error)) errorMessages.add(error.trim());
 String stderr = String.join(System.lineSeparator(), errorMessages);
 return new RunnerResult(exitCode, process.timedOut(), session, summary, List.of(), usage, stderr);
 }
 public static Map<String,Object> deepSeekUsage(List<CliEvent> events) {
 Map<String,Object> total = new LinkedHashMap<>();
 boolean found = false;
 for (CliEvent event : events) {
 if (event == null || event.type() != CliEventType.USAGE) continue;
 Object value = event.data().get("normalizedUsage");
 if (!(value instanceof Map<?,?> usage)) continue;
 found = true;
 for (Map.Entry<?,?> entry : usage.entrySet()) {
 String key = String.valueOf(entry.getKey());
 long amount = number(entry.getValue());
 long previous = total.get(key) instanceof Number number ? number.longValue() : 0L; total.put(key, previous + amount);
 }
 }
 return found ? total : Map.of();
 }
 private static Map<String,Object> codexUsage(List<CliEvent> events) {
 for (int i = events.size() - 1; i >= 0; i--) {
 CliEvent event = events.get(i);
 if (event == null || event.type() != CliEventType.COMPLETED) continue;
 Object nested = event.data().get("usage");
 if (nested instanceof Map<?,?> usage) return copyMap(usage);
 return copyMap(event.data());
 }
 return Map.of();
 }
 private static Map<String,Object> copyMap(Map<?,?> source) {
 Map<String,Object> result = new LinkedHashMap<>();
 for (Map.Entry<?,?> entry : source.entrySet()) result.put(String.valueOf(entry.getKey()), entry.getValue());
 return result;
 }
 private static long number(Object value) { return value instanceof Number number ? number.longValue() : 0L; }
 private static boolean blank(String value) { return value == null || value.isBlank(); }
}

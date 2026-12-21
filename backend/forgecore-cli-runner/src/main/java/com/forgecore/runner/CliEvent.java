package com.forgecore.runner;
import java.util.Map;
public record CliEvent(CliEventType type, String message, Map<String, Object> data) {
  public CliEvent { data = data == null ? Map.of() : Map.copyOf(data); }
}

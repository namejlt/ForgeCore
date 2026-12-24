package com.forgecore.runner;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Builds a minimal child environment so control-plane secrets never leak into CLI or shell nodes. */
public final class ProcessEnvironment {
  private static final Set<String> SAFE_KEYS = Set.of(
      "PATH", "SYSTEMROOT", "WINDIR", "COMSPEC", "PATHEXT", "TEMP", "TMP", "TMPDIR",
      "HOME", "USERPROFILE", "HOMEDRIVE", "HOMEPATH", "LANG", "LC_ALL", "LC_CTYPE",
      "TZ", "TERM", "SHELL", "OS", "NUMBER_OF_PROCESSORS", "PROCESSOR_ARCHITECTURE");

  private ProcessEnvironment() {}

  public static void sanitize(ProcessBuilder builder) {
    sanitize(builder, System.getenv(), Map.of());
  }

  public static void sanitize(ProcessBuilder builder, Map<String, String> inherited, Map<String, String> overrides) {
    builder.environment().clear();
    if (inherited != null) {
      for (Map.Entry<String, String> entry : new LinkedHashMap<>(inherited).entrySet()) {
        if (entry.getKey() != null && entry.getValue() != null && SAFE_KEYS.contains(entry.getKey().toUpperCase(Locale.ROOT))) {
          builder.environment().put(entry.getKey(), entry.getValue());
        }
      }
    }
    if (overrides != null) builder.environment().putAll(overrides);
  }
}

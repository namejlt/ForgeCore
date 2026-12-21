package com.forgecore.app.common;
import java.util.*;
public final class ApiMaps {
  private ApiMaps() {}
  public static Map<String,Object> camel(Map<String,Object> source) {
    if (source == null) return Map.of();
    Map<String,Object> result = new LinkedHashMap<>();
    for (Map.Entry<String,Object> entry : source.entrySet()) result.put(camelKey(entry.getKey()), entry.getValue());
    return result;
  }
  public static List<Map<String,Object>> camel(List<Map<String,Object>> source) {
    return source == null ? List.of() : source.stream().map(ApiMaps::camel).toList();
  }
  private static String camelKey(String key) { StringBuilder out = new StringBuilder(); boolean upper = false; for (char c : key.toCharArray()) { if (c == '_') { upper = true; continue; } out.append(upper ? Character.toUpperCase(c) : c); upper = false; } return out.toString(); }
}

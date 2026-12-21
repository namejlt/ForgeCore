package com.forgecore.domain.artifact;
import java.util.*;
public final class JsonSchemaValidator {
  private JsonSchemaValidator() {}
  public static List<String> validate(Map<String,Object> schema, Object value) {
    List<String> errors = new ArrayList<>(); validate(schema == null ? Map.of() : schema, value, "$", errors); return List.copyOf(errors);
  }
  private static void validate(Map<String,Object> schema, Object value, String path, List<String> errors) {
    if (schema == null || schema.isEmpty()) return;
    Object type = schema.get("type");
    if (type instanceof String expected && !matchesType(expected, value)) { errors.add(path + " must be " + expected); return; }
    if (type instanceof Collection<?> types && types.stream().noneMatch(t -> matchesType(String.valueOf(t), value))) { errors.add(path + " has unsupported type"); return; }
    if (schema.get("enum") instanceof Collection<?> values && values.stream().noneMatch(v -> Objects.equals(v, value))) errors.add(path + " is not in enum");
    if (value instanceof Map<?,?> object) {
      if (schema.get("required") instanceof Collection<?> required) for (Object key : required) if (!object.containsKey(String.valueOf(key))) errors.add(path + "." + key + " is required");
      Map<?,?> properties = schema.get("properties") instanceof Map<?,?> p ? p : Map.of();
      for (Map.Entry<?,?> entry : properties.entrySet()) if (object.containsKey(String.valueOf(entry.getKey())) && entry.getValue() instanceof Map<?,?> child) validate(castMap(child), object.get(String.valueOf(entry.getKey())), path + "." + entry.getKey(), errors);
      if (Boolean.FALSE.equals(schema.get("additionalProperties"))) for (Object key : object.keySet()) if (!properties.containsKey(key)) errors.add(path + "." + key + " is not allowed");
    }
    if (value instanceof Collection<?> items && schema.get("items") instanceof Map<?,?> itemSchema) { int i = 0; for (Object item : items) validate(castMap(itemSchema), item, path + "[" + (i++) + "]", errors); }
    if (value instanceof String text) { if (schema.get("minLength") instanceof Number n && text.length() < n.intValue()) errors.add(path + " is too short"); if (schema.get("maxLength") instanceof Number n && text.length() > n.intValue()) errors.add(path + " is too long"); }
    if (value instanceof Number number) { if (schema.get("minimum") instanceof Number n && number.doubleValue() < n.doubleValue()) errors.add(path + " is below minimum"); if (schema.get("maximum") instanceof Number n && number.doubleValue() > n.doubleValue()) errors.add(path + " exceeds maximum"); }
  }
  private static boolean matchesType(String type, Object value) { return switch (type) { case "object" -> value instanceof Map<?,?>; case "array" -> value instanceof Collection<?>; case "string" -> value instanceof String; case "number" -> value instanceof Number; case "integer" -> value instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue()); case "boolean" -> value instanceof Boolean; case "null" -> value == null; default -> true; }; }
  @SuppressWarnings("unchecked") private static Map<String,Object> castMap(Map<?,?> value) { Map<String,Object> result = new LinkedHashMap<>(); value.forEach((k,v) -> result.put(String.valueOf(k), v)); return result; }
}

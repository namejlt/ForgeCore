package com.forgecore.domain.workflow;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Shared runtime semantics so local and Temporal execution cannot drift. */
public final class WorkflowSemantics {
  public static final String JOIN_ALL_SUCCESS = "all_success";
  public static final String JOIN_NONE_FAILED_MIN_ONE_SUCCESS = "none_failed_min_one_success";

  private static final Set<NodeType> SUPPORTED_NODE_TYPES = EnumSet.of(
      NodeType.START,
      NodeType.END,
      NodeType.AGENT,
      NodeType.HUMAN_GATE,
      NodeType.QUALITY_GATE,
      NodeType.SCRIPT,
      NodeType.GIT,
      NodeType.BUILD,
      NodeType.TEST);

  private WorkflowSemantics() {}

  public static boolean isSupportedNodeType(NodeType type) {
    return type != null && SUPPORTED_NODE_TYPES.contains(type);
  }

  public static Set<NodeType> supportedNodeTypes() {
    return Set.copyOf(SUPPORTED_NODE_TYPES);
  }

  public static boolean shouldExecute(
      List<WorkflowEdge> incoming,
      Map<String, Map<String, Object>> outputs,
      Set<String> resolvedKeys,
      String joinRule) {
    if (incoming == null || incoming.isEmpty()) return true;
    if (resolvedKeys != null) {
      for (WorkflowEdge edge : incoming) {
        if (!resolvedKeys.contains(edge.fromKey())) return false;
      }
    }
    int successfulIncoming = 0;
    int selected = 0;
    for (WorkflowEdge edge : incoming) {
      Map<String, Object> output = outputs == null ? null : outputs.get(edge.fromKey());
      if (output == null) continue;
      successfulIncoming++;
      if (matches(edge.condition(), output)) selected++;
    }
    if (JOIN_NONE_FAILED_MIN_ONE_SUCCESS.equalsIgnoreCase(normalizeJoinRule(joinRule))) {
      return selected > 0;
    }
    return successfulIncoming > 0 && selected == successfulIncoming;
  }

  public static String normalizeJoinRule(String value) {
    if (value == null || value.isBlank()) return JOIN_ALL_SUCCESS;
    String normalized = value.trim().toLowerCase(java.util.Locale.ROOT);
    if (JOIN_ALL_SUCCESS.equals(normalized) || JOIN_NONE_FAILED_MIN_ONE_SUCCESS.equals(normalized)) {
      return normalized;
    }
    throw new IllegalArgumentException("Unsupported join rule: " + value);
  }

  public static boolean matches(String condition, Map<String, Object> output) {
    if (condition == null || condition.isBlank()) return true;
    String expression = condition.trim();
    Operator operator = findOperator(expression);
    if (operator != null) {
      String path = expression.substring(0, operator.position()).trim();
      String expectedText = expression.substring(operator.position() + 2).trim();
      Object actual = resolveValue(output, path);
      Object expected = parseLiteral(expectedText);
      boolean equal = valuesEqual(actual, expected);
      return operator.equals() ? equal : !equal;
    }
    String path = expression;
    boolean negate = false;
    while (path.startsWith("!")) {
      negate = !negate;
      path = path.substring(1).trim();
    }
    boolean truthy = truthy(resolveValue(output, path));
    return negate ? !truthy : truthy;
  }

  public static Object resolveValue(Map<String, Object> output, String rawPath) {
    if (output == null || rawPath == null) return null;
    String path = rawPath.trim();
    if (path.startsWith("$.")) path = path.substring(2);
    if (path.startsWith(".")) path = path.substring(1);
    if (path.isBlank()) return output;
    if (output.containsKey(path)) return output.get(path);
    Object current = output;
    for (String segment : path.split("\\.")) {
      if (!(current instanceof Map<?, ?> map)) return null;
      current = map.get(segment);
      if (current == null) return null;
    }
    return current;
  }

  private static Operator findOperator(String expression) {
    boolean single = false;
    boolean dbl = false;
    for (int i = 0; i < expression.length() - 1; i++) {
      char c = expression.charAt(i);
      if (c == '\'' && !dbl) single = !single;
      else if (c == '"' && !single) dbl = !dbl;
      if (single || dbl) continue;
      String pair = expression.substring(i, i + 2);
      if ("==".equals(pair)) return new Operator(i, true);
      if ("!=".equals(pair)) return new Operator(i, false);
    }
    return null;
  }

  private static Object parseLiteral(String raw) {
    String value = raw.trim();
    if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
        || (value.startsWith("'") && value.endsWith("'")))) {
      return value.substring(1, value.length() - 1)
          .replace("\\\"", "\"")
          .replace("\\'", "'")
          .replace("\\\\", "\\");
    }
    if ("true".equalsIgnoreCase(value)) return Boolean.TRUE;
    if ("false".equalsIgnoreCase(value)) return Boolean.FALSE;
    if ("null".equalsIgnoreCase(value)) return null;
    BigDecimal number = decimal(value);
    return number == null ? value : number;
  }

  private static boolean valuesEqual(Object actual, Object expected) {
    if (actual == null || expected == null) return actual == expected;
    BigDecimal left = actual instanceof BigDecimal decimal ? decimal
        : actual instanceof Number number ? BigDecimal.valueOf(number.doubleValue()) : decimal(String.valueOf(actual));
    BigDecimal right = expected instanceof BigDecimal decimal ? decimal
        : expected instanceof Number number ? BigDecimal.valueOf(number.doubleValue()) : decimal(String.valueOf(expected));
    if (left != null && right != null && (actual instanceof Number || expected instanceof Number
        || actual instanceof BigDecimal || expected instanceof BigDecimal)) {
      return left.compareTo(right) == 0;
    }
    if (actual instanceof Boolean || expected instanceof Boolean) {
      return String.valueOf(actual).equalsIgnoreCase(String.valueOf(expected));
    }
    return String.valueOf(actual).equalsIgnoreCase(String.valueOf(expected));
  }

  private static BigDecimal decimal(String value) {
    try {
      return value == null || value.isBlank() ? null : new BigDecimal(value.trim());
    } catch (NumberFormatException ex) {
      return null;
    }
  }

  private static boolean truthy(Object value) {
    if (value == null) return false;
    if (value instanceof Boolean bool) return bool;
    if (value instanceof Number number) return new BigDecimal(number.toString()).signum() != 0;
    if (value instanceof CharSequence text) {
      String normalized = text.toString().trim();
      return !normalized.isEmpty() && !"false".equalsIgnoreCase(normalized) && !"0".equals(normalized);
    }
    if (value instanceof Collection<?> collection) return !collection.isEmpty();
    if (value instanceof Map<?, ?> map) return !map.isEmpty();
    return true;
  }

  private record Operator(int position, boolean equals) {}
}


package com.forgecore.app.artifact;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.stereotype.Service;
@Service
public class ArtifactDiffService {
  public ArtifactDiff diff(String fromId, String toId, String contentType, byte[] left, byte[] right) {
    boolean binary = contentType != null && (contentType.startsWith("image/") || contentType.contains("octet-stream"));
    if (binary) return new ArtifactDiff(fromId, toId, true, List.of(), List.of());
    List<String> a = lines(left), b = lines(right);
    Map<String,Integer> counts = new LinkedHashMap<>(); for (String line : a) counts.merge("A:" + line, 1, Integer::sum);
    List<String> added = new ArrayList<>(); for (String line : b) { if (counts.getOrDefault("A:" + line, 0) > 0) counts.merge("A:" + line, -1, Integer::sum); else added.add(line); }
    counts.clear(); for (String line : b) counts.merge("B:" + line, 1, Integer::sum);
    List<String> removed = new ArrayList<>(); for (String line : a) { if (counts.getOrDefault("B:" + line, 0) > 0) counts.merge("B:" + line, -1, Integer::sum); else removed.add(line); }
    return new ArtifactDiff(fromId, toId, false, List.copyOf(added), List.copyOf(removed));
  }
  private static List<String> lines(byte[] bytes) { String value = new String(bytes == null ? new byte[0] : bytes, StandardCharsets.UTF_8); return value.isEmpty() ? List.of() : List.of(value.split("\\R", -1)); }
}

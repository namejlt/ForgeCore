package com.forgecore.domain.quality;
import java.time.Instant;
import java.util.*;
public final class QualityGatePolicy {
  private QualityGatePolicy() {}
  public static QualityGateResult evaluate(List<QualityCheckInput> checks, Instant now) {
    if (checks == null || checks.isEmpty()) return new QualityGateResult(QualityGateResult.Decision.WARN, 0, 0, List.of());
    int blockingFailures = 0, waived = 0, nonBlockingFailures = 0; List<String> evaluated = new ArrayList<>();
    for (QualityCheckInput check : checks) {
      evaluated.add(check.checkCode()); boolean failed = Set.of("failed", "error").contains(check.status()); boolean warning = "warning".equals(check.status()); if (!failed && !warning) continue;
      boolean activeWaiver = check.waiverValidUntil() != null && check.waiverValidUntil().isAfter(now) && check.waiverRevokedAt() == null;
      if (activeWaiver) { waived++; continue; } if (failed && check.blocking()) blockingFailures++; else nonBlockingFailures++;
    }
    var decision = blockingFailures > 0 ? QualityGateResult.Decision.BLOCK : nonBlockingFailures > 0 ? QualityGateResult.Decision.WARN : QualityGateResult.Decision.PASS;
    return new QualityGateResult(decision, blockingFailures, waived, List.copyOf(evaluated));
  }
}

package com.forgecore.domain.quality;
import static org.assertj.core.api.Assertions.assertThat;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
class QualityGatePolicyTest {
  @Test void blockingFailureBlocksGate() { var result = QualityGatePolicy.evaluate(List.of(new QualityCheckInput("unit-tests", "failed", true, null, null)), Instant.now()); assertThat(result.decision()).isEqualTo(QualityGateResult.Decision.BLOCK); assertThat(result.blockingFailures()).isEqualTo(1); }
  @Test void activeWaiverAllowsGateButExpiredWaiverDoesNot() { Instant now = Instant.parse("2026-12-21T00:00:00Z"); assertThat(QualityGatePolicy.evaluate(List.of(new QualityCheckInput("unit-tests", "failed", true, now.plusSeconds(60), null)), now).decision()).isEqualTo(QualityGateResult.Decision.PASS); assertThat(QualityGatePolicy.evaluate(List.of(new QualityCheckInput("unit-tests", "failed", true, now.minusSeconds(1), null)), now).decision()).isEqualTo(QualityGateResult.Decision.BLOCK); }
}

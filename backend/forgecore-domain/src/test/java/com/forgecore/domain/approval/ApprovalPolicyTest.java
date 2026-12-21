package com.forgecore.domain.approval;
import static org.assertj.core.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
class ApprovalPolicyTest {
  @Test void approveContinuesRun() {
    var result = ApprovalPolicy.decide(ApprovalStatus.PENDING, GateType.G01, new ApprovalCommand(ApprovalDecision.APPROVE, "ok", null, null, null, null, null, null), false);
    assertThat(result.status()).isEqualTo(ApprovalStatus.APPROVED); assertThat(result.runMayContinue()).isTrue();
  }
  @Test void approveWithChangesRequiresEditableGateAndVersion() {
    var cmd = new ApprovalCommand(ApprovalDecision.APPROVE_WITH_CHANGES, "fix", UUID.randomUUID(), null, null, null, null, null);
    assertThatThrownBy(() -> ApprovalPolicy.decide(ApprovalStatus.PENDING, GateType.G02, cmd, false)).hasMessageContaining("does not allow");
    assertThat(ApprovalPolicy.decide(ApprovalStatus.PENDING, GateType.G02, cmd, true).status()).isEqualTo(ApprovalStatus.APPROVED);
  }
  @Test void requestChangesRequiresFeedbackAndTarget() {
    var bad = new ApprovalCommand(ApprovalDecision.REQUEST_CHANGES, null, null, null, null, null, null, null);
    assertThatThrownBy(() -> ApprovalPolicy.decide(ApprovalStatus.PENDING, GateType.G02, bad, true)).hasMessageContaining("required");
  }
  @Test void informationAndEscalationAreReliableTransitions() {
    var info = new ApprovalCommand(ApprovalDecision.PROVIDE_INFORMATION, null, null, null, null, "need screenshots", null, null);
    assertThat(ApprovalPolicy.decide(ApprovalStatus.PENDING, GateType.G01, info, false).requiresHumanInput()).isTrue();
    var esc = new ApprovalCommand(ApprovalDecision.ESCALATE, null, null, null, null, null, UUID.randomUUID(), "owner unavailable");
    assertThat(ApprovalPolicy.decide(ApprovalStatus.PENDING, GateType.G04, esc, false).status()).isEqualTo(ApprovalStatus.ESCALATED);
  }
}

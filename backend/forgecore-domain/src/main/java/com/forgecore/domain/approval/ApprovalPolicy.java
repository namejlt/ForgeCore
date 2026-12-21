package com.forgecore.domain.approval;
import com.forgecore.domain.DomainValidationException;
import java.util.Objects;
public final class ApprovalPolicy {
  private ApprovalPolicy() {}
  public static ApprovalTransition decide(ApprovalStatus current, GateType gate, ApprovalCommand command, boolean canEditArtifact) {
    Objects.requireNonNull(gate, "gate");
    Objects.requireNonNull(command, "command");
    if (current != ApprovalStatus.PENDING && current != ApprovalStatus.ESCALATED) {
      throw new DomainValidationException("Approval is not actionable in status " + current);
    }
    return switch (command.decision()) {
      case APPROVE -> new ApprovalTransition(ApprovalStatus.APPROVED, true, false, false);
      case APPROVE_WITH_CHANGES -> {
        if (!canEditArtifact) throw new DomainValidationException("Gate does not allow artifact edits");
        if (command.artifactVersionId() == null) throw new DomainValidationException("artifactVersionId is required for approve_with_changes");
        yield new ApprovalTransition(ApprovalStatus.APPROVED, true, false, false);
      }
      case REQUEST_CHANGES -> {
        if (blank(command.feedbackTargetNodeKey()) || blank(command.feedback())) throw new DomainValidationException("feedbackTargetNodeKey and feedback are required");
        yield new ApprovalTransition(ApprovalStatus.CHANGES_REQUESTED, false, true, false);
      }
      case PROVIDE_INFORMATION -> {
        if (blank(command.informationRequest())) throw new DomainValidationException("informationRequest is required");
        yield new ApprovalTransition(ApprovalStatus.INFORMATION_REQUIRED, false, false, true);
      }
      case ESCALATE -> {
        if (command.targetApproverUserId() == null && blank(command.escalationReason())) throw new DomainValidationException("targetApproverUserId or escalationReason is required");
        yield new ApprovalTransition(ApprovalStatus.ESCALATED, false, false, false);
      }
      case REJECT -> new ApprovalTransition(ApprovalStatus.REJECTED, false, false, false);
      case CANCEL -> new ApprovalTransition(ApprovalStatus.CANCELLED, false, false, false);
    };
  }
  private static boolean blank(String value) { return value == null || value.isBlank(); }
}

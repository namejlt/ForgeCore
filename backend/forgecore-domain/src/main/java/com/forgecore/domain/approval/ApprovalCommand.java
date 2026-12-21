package com.forgecore.domain.approval;
import java.util.UUID;
public record ApprovalCommand(ApprovalDecision decision, String comment, UUID artifactVersionId,
    String feedbackTargetNodeKey, String feedback, String informationRequest,
    UUID targetApproverUserId, String escalationReason) {}

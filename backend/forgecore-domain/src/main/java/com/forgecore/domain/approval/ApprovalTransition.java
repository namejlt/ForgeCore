package com.forgecore.domain.approval;
public record ApprovalTransition(ApprovalStatus status, boolean runMayContinue,
    boolean requiresNewAttempt, boolean requiresHumanInput) {}

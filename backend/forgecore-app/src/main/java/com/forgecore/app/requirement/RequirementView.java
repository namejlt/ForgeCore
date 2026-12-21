package com.forgecore.app.requirement;
import java.time.Instant;
import java.util.UUID;
public record RequirementView(UUID id, UUID projectId, String requirementKey, String title, String requirementType, String priority, String status, int currentVersionNo, UUID ownerUserId, Instant createdAt, Instant updatedAt) {}

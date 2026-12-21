package com.forgecore.app.auth;
import java.time.Instant;
import java.util.UUID;
public record RefreshTokenRecord(UUID id, UUID organizationId, UUID userId, String tokenHash, Instant expiresAt, Instant revokedAt) {}

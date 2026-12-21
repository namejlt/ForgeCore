package com.forgecore.app.auth;
import java.util.Set;
import java.util.UUID;
public record LoginUser(UUID userId, UUID organizationId, String username, String displayName, String passwordHash, String status, Set<String> roles) {}

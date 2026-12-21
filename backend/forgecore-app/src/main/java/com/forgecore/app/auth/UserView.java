package com.forgecore.app.auth;
import java.util.Set;
import java.util.UUID;
public record UserView(UUID id, UUID organizationId, String username, String displayName, Set<String> roles) {}

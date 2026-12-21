package com.forgecore.app.auth;
import java.time.Instant;
public record AuthResponse(String accessToken, Instant expiresAt, UserView user) {}

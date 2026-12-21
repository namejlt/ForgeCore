package com.forgecore.app.auth;
import java.time.Instant;
public record TokenPair(String accessToken, String refreshToken, Instant accessExpiresAt, Instant refreshExpiresAt, UserView user) {}

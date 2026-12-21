package com.forgecore.app.auth;
import jakarta.validation.constraints.NotBlank;
public record LoginRequest(@NotBlank String organizationCode, @NotBlank String username, @NotBlank String password) {}

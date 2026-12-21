package com.forgecore.app.auth;
import java.time.Instant;
import java.util.*;
public interface AuthRepository {
  Optional<UUID> resolveOrganization(String organizationCode);
  Optional<LoginUser> findLoginUser(UUID organizationId, String username);
  Optional<LoginUser> findUser(UUID organizationId, UUID userId);
  void saveRefreshToken(UUID organizationId, UUID userId, UUID tokenId, String tokenHash, Instant expiresAt);
  Optional<RefreshTokenRecord> findRefreshToken(UUID organizationId, String tokenHash);
  boolean revokeRefreshToken(UUID organizationId, UUID tokenId, Instant revokedAt);
  boolean isLoginLocked(UUID organizationId, UUID userId);
  void recordFailedLogin(UUID organizationId, UUID userId);
  void clearFailedLogins(UUID organizationId, UUID userId);
}

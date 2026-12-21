package com.forgecore.app.auth;
import static org.assertj.core.api.Assertions.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
class AuthServiceTest {
  private final UUID org = UUID.randomUUID(); private final UUID user = UUID.randomUUID();
  @Test void loginIssuesTokenAndRefreshRotatesIt() {
    var repo = new FakeRepo();
    var service = new AuthService(repo, new JwtService("forgecore-test"), new PasswordEncoder() { public String encode(CharSequence raw) { return "encoded:" + raw; } public boolean matches(CharSequence raw, String encoded) { return encoded.equals("encoded:" + raw); } });
    var pair = service.login(new LoginRequest("TEST", "admin", "secret"));
    assertThat(pair.accessToken()).isNotBlank(); assertThat(pair.user().roles()).contains("ADMIN"); assertThat(repo.refresh).hasSize(1);
    var refreshed = service.refresh(pair.refreshToken());
    assertThat(refreshed.accessToken()).isNotBlank(); assertThat(repo.revoked).hasSize(1); assertThat(repo.refresh).hasSize(2);
  }
  @Test void invalidPasswordIsRejected() {
    var repo = new FakeRepo(); var service = new AuthService(repo, new JwtService("forgecore-test"), new PasswordEncoder() { public String encode(CharSequence raw) { return "encoded:" + raw; } public boolean matches(CharSequence raw, String encoded) { return false; } });
    assertThatThrownBy(() -> service.login(new LoginRequest("TEST", "admin", "bad"))).isInstanceOf(BadCredentialsException.class);
  }
  @Test void locksAccountAfterRepeatedFailures() { var repo = new FakeRepo(); var service = new AuthService(repo, new JwtService("forgecore-test"), new PasswordEncoder() { public String encode(CharSequence raw) { return "encoded:" + raw; } public boolean matches(CharSequence raw, String encoded) { return encoded.equals("encoded:" + raw); } }); for (int i = 0; i < 5; i++) assertThatThrownBy(() -> service.login(new LoginRequest("TEST", "admin", "bad"))).isInstanceOf(BadCredentialsException.class); assertThat(repo.locked).isTrue(); assertThatThrownBy(() -> service.login(new LoginRequest("TEST", "admin", "secret"))).hasMessageContaining("locked"); repo.locked = false; assertThat(service.login(new LoginRequest("TEST", "admin", "secret")).accessToken()).isNotBlank(); }
  final class FakeRepo implements AuthRepository {
    final List<RefreshTokenRecord> refresh = new ArrayList<>(); final List<UUID> revoked = new ArrayList<>(); int failed; boolean locked;
    public Optional<UUID> resolveOrganization(String code) { return "TEST".equals(code) ? Optional.of(org) : Optional.empty(); }
    public Optional<LoginUser> findLoginUser(UUID organizationId, String username) { return Optional.of(new LoginUser(user, org, "admin", "Admin", "encoded:secret", "active", Set.of("ADMIN"))); }
    public Optional<LoginUser> findUser(UUID organizationId, UUID userId) { return findLoginUser(organizationId, "admin"); }
    public void saveRefreshToken(UUID organizationId, UUID userId, UUID tokenId, String tokenHash, Instant expiresAt) { refresh.add(new RefreshTokenRecord(tokenId, org, user, tokenHash, expiresAt, null)); }
    public Optional<RefreshTokenRecord> findRefreshToken(UUID organizationId, String tokenHash) { return refresh.stream().filter(r -> r.tokenHash().equals(tokenHash) && r.revokedAt() == null).findFirst(); }
    public boolean isLoginLocked(UUID organizationId, UUID userId) { return locked; }
    public void recordFailedLogin(UUID organizationId, UUID userId) { if (++failed >= 5) locked = true; }
    public void clearFailedLogins(UUID organizationId, UUID userId) { failed = 0; locked = false; }
    public boolean revokeRefreshToken(UUID organizationId, UUID tokenId, Instant revokedAt) { revoked.add(tokenId); for (int i = 0; i < refresh.size(); i++) { var r = refresh.get(i); if (r.id().equals(tokenId)) refresh.set(i, new RefreshTokenRecord(r.id(), r.organizationId(), r.userId(), r.tokenHash(), r.expiresAt(), revokedAt)); } return true; }
  }
}

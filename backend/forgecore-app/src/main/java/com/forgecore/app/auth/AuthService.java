package com.forgecore.app.auth;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
@Service
public class AuthService {
  private final AuthRepository repository; private final JwtService jwt; private final PasswordEncoder passwords; private final SecureRandom random = new SecureRandom();
  public AuthService(AuthRepository repository, JwtService jwt, PasswordEncoder passwords) { this.repository = repository; this.jwt = jwt; this.passwords = passwords; }
  public TokenPair login(LoginRequest request) {
    UUID orgId = repository.resolveOrganization(request.organizationCode()).orElseThrow(() -> new BadCredentialsException("Invalid credentials"));
    LoginUser user = repository.findLoginUser(orgId, request.username()).orElseThrow(() -> new BadCredentialsException("Invalid credentials"));
    if (!"active".equals(user.status())) throw new BadCredentialsException("Invalid credentials"); if (repository.isLoginLocked(orgId, user.userId())) throw new BadCredentialsException("Account temporarily locked"); if (!passwords.matches(request.password(), user.passwordHash())) { repository.recordFailedLogin(orgId, user.userId()); throw new BadCredentialsException("Invalid credentials"); } repository.clearFailedLogins(orgId, user.userId());
    return issue(user);
  }
  public TokenPair refresh(String cookieValue) {
    if (cookieValue == null || cookieValue.isBlank()) throw new BadCredentialsException("Refresh token missing");
    UUID orgId = orgIdFromCookie(cookieValue); String token = tokenFromCookie(cookieValue); String hash = sha256(token);
    RefreshTokenRecord record = repository.findRefreshToken(orgId, hash).orElseThrow(() -> new BadCredentialsException("Invalid refresh token"));
    if (record.revokedAt() != null || record.expiresAt().isBefore(Instant.now())) throw new BadCredentialsException("Refresh token expired");
    LoginUser user = repository.findUser(orgId, record.userId()).orElseThrow(() -> new BadCredentialsException("User unavailable"));
    if (!"active".equals(user.status())) throw new BadCredentialsException("User disabled");
    repository.revokeRefreshToken(orgId, record.id(), Instant.now());
    return issue(user);
  }
  public void logout(String cookieValue) { if (cookieValue == null || cookieValue.isBlank()) return; UUID orgId = orgIdFromCookie(cookieValue); repository.findRefreshToken(orgId, sha256(tokenFromCookie(cookieValue))).ifPresent(r -> repository.revokeRefreshToken(orgId, r.id(), Instant.now())); }
  private TokenPair issue(LoginUser user) {
    byte[] bytes = new byte[32]; random.nextBytes(bytes); String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); UUID id = UUID.randomUUID(); Instant expires = Instant.now().plus(7, ChronoUnit.DAYS);
    repository.saveRefreshToken(user.organizationId(), user.userId(), id, sha256(raw), expires);
    return new TokenPair(jwt.issueAccessToken(user), user.organizationId() + "." + raw, Instant.now().plus(15, ChronoUnit.MINUTES), expires, new UserView(user.userId(), user.organizationId(), user.username(), user.displayName(), user.roles()));
  }
  private static UUID orgIdFromCookie(String cookie) { int dot = cookie.indexOf('.'); if (dot <= 0) throw new BadCredentialsException("Invalid refresh token"); try { return UUID.fromString(cookie.substring(0, dot)); } catch (IllegalArgumentException ex) { throw new BadCredentialsException("Invalid refresh token"); } }
  private static String tokenFromCookie(String cookie) { int dot = cookie.indexOf('.'); if (dot <= 0) throw new BadCredentialsException("Invalid refresh token"); return cookie.substring(dot + 1); }
  private static String sha256(String value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); } catch (Exception ex) { throw new IllegalStateException(ex); } }
}

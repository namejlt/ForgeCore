package com.forgecore.app.auth;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
  private final AuthService service; private final boolean secureCookie;
  public AuthController(AuthService service, @Value("${forgecore.security.cookie-secure:false}") boolean secureCookie) { this.service = service; this.secureCookie = secureCookie; }
  @PostMapping("/login") public AuthResponse login(@Valid @RequestBody LoginRequest request, HttpServletResponse response) { TokenPair pair = service.login(request); setCookie(response, pair.refreshToken(), Duration.ofDays(7)); return new AuthResponse(pair.accessToken(), pair.accessExpiresAt(), pair.user()); }
  @PostMapping("/refresh") public AuthResponse refresh(@CookieValue(name = "forgecore_refresh", required = false) String refresh, HttpServletResponse response) { TokenPair pair = service.refresh(refresh); setCookie(response, pair.refreshToken(), Duration.ofDays(7)); return new AuthResponse(pair.accessToken(), pair.accessExpiresAt(), pair.user()); }
  @PostMapping("/logout") public void logout(@CookieValue(name = "forgecore_refresh", required = false) String refresh, HttpServletResponse response) { service.logout(refresh); setCookie(response, "", Duration.ZERO); }
  @GetMapping("/me") public UserView me(@AuthenticationPrincipal Jwt jwt) { return new UserView(java.util.UUID.fromString(jwt.getSubject()), java.util.UUID.fromString(jwt.getClaimAsString("org_id")), jwt.getClaimAsString("username"), jwt.getClaimAsString("display_name") == null ? jwt.getClaimAsString("username") : jwt.getClaimAsString("display_name"), java.util.Set.copyOf(jwt.getClaimAsStringList("roles") == null ? java.util.Set.of() : new java.util.LinkedHashSet<>(jwt.getClaimAsStringList("roles")))); }
  private void setCookie(HttpServletResponse response, String value, Duration maxAge) { ResponseCookie cookie = ResponseCookie.from("forgecore_refresh", value).httpOnly(true).secure(secureCookie).sameSite("Strict").path("/api/v1/auth").maxAge(maxAge).build(); response.addHeader("Set-Cookie", cookie.toString()); }
}

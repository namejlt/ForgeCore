package com.forgecore.app.common;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
public final class CurrentOrganization {
  private CurrentOrganization() {}
  public static boolean isAdmin(Jwt jwt) { java.util.List<String> roles = jwt.getClaimAsStringList("roles"); return roles != null && roles.contains("ADMIN"); }
  public static UUID require(Authentication authentication) {
    if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) throw new IllegalStateException("Authenticated JWT is required");
    String value = jwt.getClaimAsString("org_id");
    if (value == null || value.isBlank()) throw new IllegalStateException("JWT is missing org_id");
    return UUID.fromString(value);
  }
}

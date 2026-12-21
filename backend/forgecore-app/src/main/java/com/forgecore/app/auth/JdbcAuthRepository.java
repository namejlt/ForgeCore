package com.forgecore.app.auth;
import com.forgecore.app.persistence.TenantDatabase;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
@Repository
public class JdbcAuthRepository implements AuthRepository {
  private final TenantDatabase db;
  public JdbcAuthRepository(TenantDatabase db) { this.db = db; }
  @Override public Optional<UUID> resolveOrganization(String organizationCode) {
    return db.jdbc().query("SELECT organization_id FROM forgecore.fc_organization_directory WHERE code = ? AND status = 'active'", (rs, row) -> rs.getObject(1, UUID.class), organizationCode).stream().findFirst();
  }
  @Override public Optional<LoginUser> findLoginUser(UUID organizationId, String username) { return findUser(organizationId, null, username); }
  @Override public Optional<LoginUser> findUser(UUID organizationId, UUID userId) { return findUser(organizationId, userId, null); }
  private Optional<LoginUser> findUser(UUID organizationId, UUID userId, String username) {
    return db.inTenant(organizationId, jdbc -> {
      String sql = "SELECT u.id, u.organization_id, u.username, u.display_name, c.password_hash, u.status FROM forgecore.fc_user u JOIN forgecore.fc_local_credential c ON c.user_id = u.id WHERE u.organization_id = ? AND " + (userId != null ? "u.id = ?" : "u.username = ?");
      Object value = userId != null ? userId : username;
      List<LoginUser> users = jdbc.query(sql, (rs, row) -> {
        UUID id = rs.getObject("id", UUID.class);
        Set<String> roles = new LinkedHashSet<>(jdbc.queryForList("SELECT r.role_code FROM forgecore.fc_role r JOIN forgecore.fc_user_role ur ON ur.role_id = r.id WHERE ur.user_id = ? AND (ur.expires_at IS NULL OR ur.expires_at > now())", String.class, id));
        return new LoginUser(id, rs.getObject("organization_id", UUID.class), rs.getString("username"), rs.getString("display_name"), rs.getString("password_hash"), rs.getString("status"), roles);
      }, organizationId, value);
      return users.stream().findFirst();
    });
  }
  @Override public void saveRefreshToken(UUID organizationId, UUID userId, UUID tokenId, String tokenHash, Instant expiresAt) { db.inTenant(organizationId, jdbc -> { jdbc.update("INSERT INTO forgecore.fc_refresh_token(id, organization_id, user_id, token_hash, expires_at) VALUES (?, ?, ?, ?, ?)", tokenId, organizationId, userId, tokenHash, Timestamp.from(expiresAt)); return null; }); }
  @Override public Optional<RefreshTokenRecord> findRefreshToken(UUID organizationId, String tokenHash) { return db.inTenant(organizationId, jdbc -> jdbc.query("SELECT id, organization_id, user_id, token_hash, expires_at, revoked_at FROM forgecore.fc_refresh_token WHERE organization_id = ? AND token_hash = ?", (rs, row) -> { Timestamp revoked = rs.getTimestamp("revoked_at"); return new RefreshTokenRecord(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("token_hash"), rs.getTimestamp("expires_at").toInstant(), revoked == null ? null : revoked.toInstant()); }, organizationId, tokenHash).stream().findFirst()); }
  @Override public boolean isLoginLocked(UUID organizationId, UUID userId) { Boolean locked = db.inTenant(organizationId, jdbc -> jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_local_credential WHERE organization_id = ? AND user_id = ? AND locked_until IS NOT NULL AND locked_until > now()", Integer.class, organizationId, userId) > 0); return Boolean.TRUE.equals(locked); }
  @Override public void recordFailedLogin(UUID organizationId, UUID userId) { db.inTenant(organizationId, jdbc -> { jdbc.update("UPDATE forgecore.fc_local_credential SET failed_attempts = failed_attempts + 1, locked_until = CASE WHEN failed_attempts + 1 >= 5 THEN now() + interval '15 minutes' ELSE locked_until END, updated_at = now() WHERE organization_id = ? AND user_id = ?", organizationId, userId); return null; }); }
  @Override public void clearFailedLogins(UUID organizationId, UUID userId) { db.inTenant(organizationId, jdbc -> { jdbc.update("UPDATE forgecore.fc_local_credential SET failed_attempts = 0, locked_until = NULL, updated_at = now() WHERE organization_id = ? AND user_id = ?", organizationId, userId); return null; }); }
  @Override public boolean revokeRefreshToken(UUID organizationId, UUID tokenId, Instant revokedAt) { Boolean updated = db.inTenant(organizationId, jdbc -> jdbc.update("UPDATE forgecore.fc_refresh_token SET revoked_at = ? WHERE id = ? AND organization_id = ? AND revoked_at IS NULL", Timestamp.from(revokedAt), tokenId, organizationId) == 1); return Boolean.TRUE.equals(updated); }
}

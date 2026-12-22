package com.forgecore.app.security;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class MultipartIdempotencyService {
  private final TenantDatabase db; private final ObjectMapper json;
  public MultipartIdempotencyService(TenantDatabase db, ObjectMapper json) { this.db = db; this.json = json; }
  public <T> T execute(UUID org, UUID user, String operation, String key, String requestHash, Class<T> resultType, Supplier<T> action) {
    if (key == null || key.length() < 8 || key.length() > 200) throw new IllegalArgumentException("Idempotency-Key header is required and must be 8-200 characters");
    String scope = operation + ":" + user; if (scope.length() > 120) scope = sha256(scope.getBytes(StandardCharsets.UTF_8));
    Instant now = Instant.now(); String finalScope = scope;
    Claim claim = db.inTenant(org, jdbc -> {
      List<Stored> found = jdbc.query("SELECT id, request_hash, response_status, response_body::text AS response_body, status, expires_at FROM forgecore.fc_idempotency_record WHERE organization_id = ? AND scope = ? AND idempotency_key = ?", (rs, row) -> new Stored(rs.getObject("id", UUID.class), rs.getString("request_hash"), (Integer) rs.getObject("response_status"), rs.getString("response_body"), rs.getString("status"), rs.getTimestamp("expires_at").toInstant()), org, finalScope, key).stream().toList();
      if (!found.isEmpty()) {
        Stored stored = found.getFirst();
        if (!stored.requestHash().equals(requestHash)) throw new IdempotencyConflictException("Same Idempotency-Key was used with a different request");
        if (stored.expiresAt().isAfter(now) && stored.responseStatus() != null && ("completed".equals(stored.status()) || "failed".equals(stored.status()))) return new Claim(stored, false);
        if (stored.expiresAt().isAfter(now) && !"failed".equals(stored.status())) throw new IdempotencyConflictException("An identical idempotent request is already in progress");
        jdbc.update("DELETE FROM forgecore.fc_idempotency_record WHERE id = ?", stored.id());
      }
      UUID id = UUID.randomUUID(); int inserted = jdbc.update("INSERT INTO forgecore.fc_idempotency_record(id, organization_id, scope, idempotency_key, request_hash, status, expires_at) VALUES (?, ?, ?, ?, ?, 'in_progress', now() + interval '24 hours') ON CONFLICT (organization_id, scope, idempotency_key) DO NOTHING", id, org, finalScope, key, requestHash);
      if (inserted == 0) throw new IdempotencyConflictException("An identical idempotent request is already in progress");
      return new Claim(null, true);
    });
    if (!claim.claimed() && claim.stored() != null) {
      try { return json.readValue(claim.stored().responseBody() == null ? "null" : claim.stored().responseBody(), resultType); } catch (Exception ex) { throw new IllegalStateException("Cannot read stored idempotent response", ex); }
    }
    try {
      T result = action.get(); String body = json.writeValueAsString(result); Integer status = result == null ? 204 : 200;
      db.inTenant(org, jdbc -> { jdbc.update("UPDATE forgecore.fc_idempotency_record SET response_status = ?, response_body = ?::jsonb, status = 'completed', updated_at = now() WHERE organization_id = ? AND scope = ? AND idempotency_key = ?", status, body, org, finalScope, key); return null; });
      return result;
    } catch (RuntimeException ex) {
      db.inTenant(org, jdbc -> { jdbc.update("UPDATE forgecore.fc_idempotency_record SET status = 'failed', updated_at = now() WHERE organization_id = ? AND scope = ? AND idempotency_key = ?", org, finalScope, key); return null; });
      throw ex;
    } catch (Exception ex) { db.inTenant(org, jdbc -> { jdbc.update("UPDATE forgecore.fc_idempotency_record SET status = 'failed', updated_at = now() WHERE organization_id = ? AND scope = ? AND idempotency_key = ?", org, finalScope, key); return null; }); throw new IllegalStateException(ex); }
  }
  public static String multipartHash(String context, byte[] bytes) { return sha256((sha256(context.getBytes(StandardCharsets.UTF_8)) + ":" + sha256(bytes)).getBytes(StandardCharsets.UTF_8)); } public static String sha256(byte[] value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); } catch (Exception ex) { throw new IllegalStateException(ex); } }
  private record Stored(UUID id, String requestHash, Integer responseStatus, String responseBody, String status, Instant expiresAt) {}
  private record Claim(Stored stored, boolean claimed) {}
}

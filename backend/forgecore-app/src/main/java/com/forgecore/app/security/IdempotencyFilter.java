package com.forgecore.app.security;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
@Component @Order(Ordered.LOWEST_PRECEDENCE - 10)
public class IdempotencyFilter extends OncePerRequestFilter {
  private final TenantDatabase db; private final ObjectMapper json;
  public IdempotencyFilter(TenantDatabase db, ObjectMapper json) { this.db = db; this.json = json; }
  @Override protected boolean shouldNotFilter(HttpServletRequest request) {
    String path = request.getRequestURI(); String method = request.getMethod(); if (!Set.of("POST","PUT","PATCH","DELETE").contains(method)) return true; if (!path.startsWith("/api/v1/")) return true; if (path.startsWith("/api/v1/auth/") || path.startsWith("/api/v1/webhooks/")) return true; String contentType = request.getContentType(); return contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("multipart/form-data");
  }
  @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication(); if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt)) { chain.doFilter(request, response); return; }
    String key = request.getHeader("Idempotency-Key"); if (key == null || key.length() < 8 || key.length() > 200) { writeProblem(response, 400, "INVALID_REQUEST", "Idempotency-Key header is required and must be 8-200 characters"); return; }
    UUID org = UUID.fromString(jwt.getClaimAsString("org_id")); String user = jwt.getSubject(); String scope = scope(request, user); byte[] body = request.getInputStream().readAllBytes(); String hash = sha256(body); Instant now = Instant.now();
    Optional<Record> existing = db.inTenant(org, jdbc -> find(jdbc, org, scope, key));
    if (existing.isPresent()) {
      Record record = existing.get();
      if (!record.requestHash().equals(hash)) { writeProblem(response, 409, "IDEMPOTENCY_CONFLICT", "Same Idempotency-Key was used with a different request"); return; }
      if (record.expiresAt().isAfter(now) && record.responseStatus() != null && ("completed".equals(record.status()) || "failed".equals(record.status()))) { replay(response, record); return; }
      if (record.expiresAt().isAfter(now) && !"failed".equals(record.status())) { writeProblem(response, 409, "STATE_CONFLICT", "Request with this Idempotency-Key is still processing"); return; }
      db.inTenant(org, jdbc -> { jdbc.update("DELETE FROM forgecore.fc_idempotency_record WHERE organization_id = ? AND scope = ? AND idempotency_key = ?", org, scope, key); return null; });
    }
    boolean claimed = db.inTenant(org, jdbc -> { int inserted = jdbc.update("INSERT INTO forgecore.fc_idempotency_record(id, organization_id, scope, idempotency_key, request_hash, status, expires_at) VALUES (?, ?, ?, ?, ?, 'in_progress', now() + interval '24 hours') ON CONFLICT (organization_id, scope, idempotency_key) DO NOTHING", UUID.randomUUID(), org, scope, key, hash); return inserted == 1; });
    if (!claimed) { writeProblem(response, 409, "STATE_CONFLICT", "An identical idempotent request is already in progress"); return; }
    CachedBodyHttpServletRequest wrappedRequest = new CachedBodyHttpServletRequest(request, body); ContentCachingResponseWrapper wrappedResponse = new ContentCachingResponseWrapper(response);
    try { chain.doFilter(wrappedRequest, wrappedResponse); byte[] responseBytes = wrappedResponse.getContentAsByteArray(); String responseText = new String(responseBytes, StandardCharsets.UTF_8); String jsonBody = normalizeResponseBody(responseText); int status = wrappedResponse.getStatus(); String recordStatus = status >= 200 && status < 400 ? "completed" : "failed"; db.inTenant(org, jdbc -> { jdbc.update("UPDATE forgecore.fc_idempotency_record SET response_status = ?, response_body = ?::jsonb, status = ?, updated_at = now() WHERE organization_id = ? AND scope = ? AND idempotency_key = ?", status, jsonBody, recordStatus, org, scope, key); return null; }); wrappedResponse.copyBodyToResponse(); } catch (Exception ex) { db.inTenant(org, jdbc -> { jdbc.update("UPDATE forgecore.fc_idempotency_record SET status = 'failed', updated_at = now() WHERE organization_id = ? AND scope = ? AND idempotency_key = ?", org, scope, key); return null; }); if (ex instanceof IOException io) throw io; if (ex instanceof ServletException se) throw se; throw new ServletException(ex); }
  }
  private Optional<Record> find(JdbcTemplate jdbc, UUID org, String scope, String key) { return jdbc.query("SELECT id, request_hash, response_status, response_body::text AS response_body, status, expires_at FROM forgecore.fc_idempotency_record WHERE organization_id = ? AND scope = ? AND idempotency_key = ?", (rs, row) -> new Record(rs.getObject("id", UUID.class), rs.getString("request_hash"), (Integer) rs.getObject("response_status"), rs.getString("response_body"), rs.getString("status"), rs.getTimestamp("expires_at").toInstant()), org, scope, key).stream().findFirst(); }
  private String normalizeResponseBody(String text) { if (text == null || text.isBlank()) return "null"; try { JsonNode node = json.readTree(text); return json.writeValueAsString(node); } catch (Exception ex) { try { return json.writeValueAsString(text); } catch (Exception nested) { return "\"\""; } } }
  private void replay(HttpServletResponse response, Record record) throws IOException { response.setStatus(record.responseStatus() == null ? 200 : record.responseStatus()); response.setHeader("Idempotency-Replayed", "true"); if (record.responseBody() != null && !"null".equals(record.responseBody())) { response.setContentType("application/json;charset=UTF-8"); response.getWriter().write(record.responseBody()); } }
  private void writeProblem(HttpServletResponse response, int status, String code, String detail) throws IOException { response.setStatus(status); response.setContentType("application/problem+json;charset=UTF-8"); response.getWriter().write(json.writeValueAsString(Map.of("title", status == 400 ? "Bad Request" : "Conflict", "status", status, "code", code, "detail", detail))); }
  private String scope(HttpServletRequest request, String user) { String raw = request.getMethod() + ":" + request.getRequestURI() + (request.getQueryString() == null ? "" : "?" + request.getQueryString()) + ":" + user; return raw.length() <= 120 ? raw : sha256(raw.getBytes(StandardCharsets.UTF_8)).substring(0, 120); }
  private static String sha256(byte[] value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); } catch (Exception ex) { throw new IllegalStateException(ex); } }
  private record Record(UUID id, String requestHash, Integer responseStatus, String responseBody, String status, Instant expiresAt) {}
}

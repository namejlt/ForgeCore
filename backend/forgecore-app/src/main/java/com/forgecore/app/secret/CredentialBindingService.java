package com.forgecore.app.secret;
import com.forgecore.app.persistence.TenantDatabase;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class CredentialBindingService {
  private static final Set<String> TYPES = Set.of("agent_cli","gitlab","model_api","deployment");
  private final TenantDatabase db; public CredentialBindingService(TenantDatabase db) { this.db = db; }
  public List<BindingView> list(UUID org, UUID projectId) { return db.inTenant(org, jdbc -> jdbc.query("SELECT id, project_id, user_id, binding_type, provider_kind, secret_ref, status, expires_at, created_at FROM forgecore.fc_credential_binding WHERE organization_id = ? AND (?::uuid IS NULL OR project_id = ?) ORDER BY created_at DESC", (rs, row) -> view(rs), org, projectId, projectId)); }
  public BindingView create(UUID org, UUID actor, CreateBinding request) {
    if (request == null || request.bindingType() == null || !TYPES.contains(request.bindingType()) || request.providerKind() == null || request.providerKind().isBlank() || request.secretRef() == null || !request.secretRef().matches("^(env|file|vault|k8s):.+")) throw new IllegalArgumentException("bindingType, providerKind and SecretRef scheme (env:|file:|vault:|k8s:) are required");
    if (request.projectId() != null && request.userId() != null) throw new IllegalArgumentException("Binding cannot target both project and user");
    return db.inTenant(org, jdbc -> {
      if (request.projectId() != null) { Integer c = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, request.projectId()); if (c == null || c == 0) throw new IllegalArgumentException("Project not found"); }
      if (request.userId() != null) { Integer c = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_user WHERE organization_id = ? AND id = ? AND status = 'active'", Integer.class, org, request.userId()); if (c == null || c == 0) throw new IllegalArgumentException("User not found"); }
      UUID id = UUID.randomUUID(); jdbc.update("INSERT INTO forgecore.fc_credential_binding(id, organization_id, project_id, user_id, binding_type, provider_kind, secret_ref, status, expires_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 'active', ?, ?)", id, org, request.projectId(), request.userId(), request.bindingType(), request.providerKind(), request.secretRef(), request.expiresAt() == null ? null : java.sql.Timestamp.from(request.expiresAt()), actor);
      jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, ?, 'user', ?, 'credential.binding.created', 'credential_binding', ?, ?::jsonb)", org, request.projectId(), actor, id, json(Map.of("bindingType", request.bindingType(), "providerKind", request.providerKind(), "secretRef", request.secretRef())));
      return jdbc.query("SELECT id, project_id, user_id, binding_type, provider_kind, secret_ref, status, expires_at, created_at FROM forgecore.fc_credential_binding WHERE organization_id = ? AND id = ?", (rs, row) -> view(rs), org, id).getFirst();
    });
  }
  public void disable(UUID org, UUID actor, UUID id) { db.inTenant(org, jdbc -> { int updated = jdbc.update("UPDATE forgecore.fc_credential_binding SET status = 'disabled', updated_at = now() WHERE organization_id = ? AND id = ? AND status = 'active'", org, id); if (updated == 0) throw new IllegalArgumentException("Active credential binding not found"); jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, 'user', ?, 'credential.binding.disabled', 'credential_binding', ?, '{}'::jsonb)", org, actor, id); return null; }); }
  private BindingView view(ResultSet rs) throws SQLException { java.sql.Timestamp expires = rs.getTimestamp("expires_at"); return new BindingView(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("binding_type"), rs.getString("provider_kind"), rs.getString("secret_ref"), rs.getString("status"), expires == null ? null : expires.toInstant(), rs.getTimestamp("created_at").toInstant()); }
  private String json(Object value) { try { return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(value); } catch (Exception ex) { return "{}"; } }
  public record BindingView(UUID id, UUID projectId, UUID userId, String bindingType, String providerKind, String secretRef, String status, Instant expiresAt, Instant createdAt) {}
  public record CreateBinding(UUID projectId, UUID userId, String bindingType, String providerKind, String secretRef, Instant expiresAt) {}
}

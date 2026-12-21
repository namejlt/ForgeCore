package com.forgecore.app.requirement;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.app.storage.ObjectStorage;
import com.forgecore.app.storage.StoredObject;
import com.forgecore.domain.DomainValidationException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class RequirementAttachmentService {
  private final TenantDatabase db; private final ObjectStorage storage;
  public RequirementAttachmentService(TenantDatabase db, ObjectStorage storage) { this.db = db; this.storage = storage; }
  public List<AttachmentView> list(UUID org, UUID requirementId) { return db.inTenant(org, jdbc -> { requireRequirement(jdbc, org, requirementId); return jdbc.query("SELECT id, requirement_id, filename, content_type, file_size_bytes, checksum, created_at FROM forgecore.fc_requirement_attachment WHERE organization_id = ? AND requirement_id = ? ORDER BY created_at DESC", (rs, row) -> view(rs), org, requirementId); }); }
  public AttachmentView upload(UUID org, UUID user, UUID requirementId, String filename, String contentType, byte[] bytes) {
    if (bytes == null) throw new DomainValidationException("Attachment content is required"); String safeName = safeName(filename); String contentTypeValue = contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType; String checksum = sha256(bytes);
    UUID attachmentId = UUID.randomUUID(); String objectKey = "org/" + org + "/requirement/" + requirementId + "/attachments/" + attachmentId + "/" + safeName; StoredObject stored = storage.put(objectKey, bytes, contentTypeValue);
    try { return db.inTenant(org, jdbc -> { Map<String,Object> requirement = requireRequirement(jdbc, org, requirementId); UUID projectId = (UUID) requirement.get("project_id"); jdbc.update("INSERT INTO forgecore.fc_requirement_attachment(id, organization_id, project_id, requirement_id, filename, content_type, storage_uri, file_size_bytes, checksum, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", attachmentId, org, projectId, requirementId, safeName, contentTypeValue, stored.storageUri(), stored.sizeBytes(), checksum, user); jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, ?, 'user', ?, 'requirement.attachment.uploaded', 'requirement_attachment', ?, ?::jsonb)", org, projectId, user, attachmentId, json(Map.of("filename", safeName, "checksum", checksum))); return new AttachmentView(attachmentId, requirementId, safeName, contentTypeValue, stored.sizeBytes(), checksum, java.time.Instant.now()); }); }
    catch (RuntimeException ex) { storage.delete(stored.storageUri()); throw ex; }
  }
  public AttachmentContent content(UUID org, UUID requirementId, UUID attachmentId) { return db.inTenant(org, jdbc -> { requireRequirement(jdbc, org, requirementId); AttachmentRow row = jdbc.query("SELECT id, filename, content_type, storage_uri FROM forgecore.fc_requirement_attachment WHERE organization_id = ? AND requirement_id = ? AND id = ?", (rs, r) -> new AttachmentRow(rs.getObject("id", UUID.class), rs.getString("filename"), rs.getString("content_type"), rs.getString("storage_uri")), org, requirementId, attachmentId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Attachment not found")); return new AttachmentContent(row.filename(), row.contentType(), storage.get(row.storageUri())); }); }
  public void delete(UUID org, UUID user, UUID requirementId, UUID attachmentId) { String storageUri = db.inTenant(org, jdbc -> { requireRequirement(jdbc, org, requirementId); List<String> uris = jdbc.query("SELECT storage_uri FROM forgecore.fc_requirement_attachment WHERE organization_id = ? AND requirement_id = ? AND id = ?", (rs, r) -> rs.getString(1), org, requirementId, attachmentId); if (uris.isEmpty()) throw new IllegalArgumentException("Attachment not found"); jdbc.update("DELETE FROM forgecore.fc_requirement_attachment WHERE organization_id = ? AND requirement_id = ? AND id = ?", org, requirementId, attachmentId); jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, 'user', ?, 'requirement.attachment.deleted', 'requirement_attachment', ?, '{}'::jsonb)", org, user, attachmentId); return uris.getFirst(); }); storage.delete(storageUri); }
  private Map<String,Object> requireRequirement(JdbcTemplate jdbc, UUID org, UUID requirementId) { return jdbc.queryForList("SELECT id, project_id FROM forgecore.fc_requirement WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", org, requirementId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Requirement not found")); }
  private AttachmentView view(ResultSet rs) throws SQLException { return new AttachmentView(rs.getObject("id", UUID.class), rs.getObject("requirement_id", UUID.class), rs.getString("filename"), rs.getString("content_type"), rs.getLong("file_size_bytes"), rs.getString("checksum"), rs.getTimestamp("created_at").toInstant()); }
  private static String safeName(String name) { String value = name == null || name.isBlank() ? "attachment.bin" : name.replaceAll("[^A-Za-z0-9._-]", "_"); return value.length() > 180 ? value.substring(value.length() - 180) : value; }
  private static String sha256(byte[] value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); } catch (Exception ex) { throw new IllegalStateException(ex); } }
  private static String json(Object value) { try { return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(value); } catch (Exception ex) { return "{}"; } }
  public record AttachmentView(UUID id, UUID requirementId, String filename, String contentType, long fileSizeBytes, String checksum, java.time.Instant createdAt) {}
  public record AttachmentContent(String filename, String contentType, byte[] bytes) {}
  private record AttachmentRow(UUID id, String filename, String contentType, String storageUri) {}
}

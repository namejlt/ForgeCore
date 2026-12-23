package com.forgecore.app.artifact;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.app.storage.*;
import com.forgecore.domain.DomainValidationException;
import com.forgecore.domain.artifact.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class ArtifactService {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private final TenantDatabase db; private final ObjectStorage storage; private final ObjectMapper json;
  public ArtifactService(TenantDatabase db, ObjectStorage storage, ObjectMapper json) { this.db = db; this.storage = storage; this.json = json; }
  public List<ArtifactView> list(UUID org, UUID projectId, String artifactKey, String artifactType) { return db.inTenant(org, jdbc -> { StringBuilder sql = new StringBuilder("SELECT * FROM forgecore.fc_artifact WHERE organization_id = ?"); List<Object> args = new ArrayList<>(); args.add(org); if (projectId != null) { sql.append(" AND project_id = ?"); args.add(projectId); } if (artifactKey != null && !artifactKey.isBlank()) { sql.append(" AND artifact_key = ?"); args.add(artifactKey); } if (artifactType != null && !artifactType.isBlank()) { sql.append(" AND artifact_type = ?"); args.add(artifactType); } sql.append(" ORDER BY created_at DESC"); return jdbc.query(sql.toString(), (rs, row) -> view(rs), args.toArray()); }); }
  public List<ArtifactView> listForTask(UUID org, UUID taskId) { return db.inTenant(org, jdbc -> jdbc.query("SELECT * FROM forgecore.fc_artifact WHERE organization_id = ? AND task_id = ? ORDER BY created_at DESC", (rs, row) -> view(rs), org, taskId)); }
  public String downloadUrl(UUID org, UUID id) { ArtifactView artifact = get(org, id); String uri = db.inTenant(org, jdbc -> findRawUri(jdbc, org, id)); return storage.signedGetUrl(uri, java.time.Duration.ofMinutes(5)); }
  public ArtifactView get(UUID org, UUID id) { return db.inTenant(org, jdbc -> find(jdbc, org, id)); }
  public List<ArtifactView> versions(UUID org, UUID id) { return db.inTenant(org, jdbc -> { ArtifactView current = find(jdbc, org, id); return jdbc.query("SELECT * FROM forgecore.fc_artifact WHERE organization_id = ? AND project_id = ? AND artifact_key = ? ORDER BY version_no DESC", (rs, row) -> view(rs), org, current.projectId(), current.artifactKey()); }); }
  public ArtifactView create(UUID org, UUID user, UUID projectId, UUID requirementId, UUID runId, UUID taskId, String artifactTypeValue, String artifactKey, String name, String contentType, byte[] bytes, Map<String,Object> metadata, String sourceNodeKey) {
    if (artifactTypeValue == null || artifactTypeValue.isBlank()) throw new DomainValidationException("artifactType is required");
    ArtifactType type; try { type = ArtifactType.from(artifactTypeValue); } catch (RuntimeException ex) { throw new DomainValidationException("Unsupported artifactType: " + artifactTypeValue); } Map<String,Object> meta = metadata == null ? new LinkedHashMap<>() : new LinkedHashMap<>(metadata); List<String> errors = ArtifactSchemaValidator.validate(type, contentType, meta); if (!errors.isEmpty()) throw new DomainValidationException(String.join("; ", errors));
    if (artifactKey == null || artifactKey.isBlank()) throw new DomainValidationException("artifactKey is required");
    for (int attempt = 0; attempt < 3; attempt++) {
      int version = db.inTenant(org, jdbc -> {
      Integer exists = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, projectId);
      if (exists == null || exists == 0) throw new IllegalArgumentException("Project not found");
      if (requirementId != null) requireProjectLink(jdbc, org, projectId, "SELECT count(*) FROM forgecore.fc_requirement WHERE organization_id = ? AND id = ? AND project_id = ? AND deleted_at IS NULL", requirementId, "Requirement does not belong to project");
      if (runId != null) requireProjectLink(jdbc, org, projectId, "SELECT count(*) FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ? AND project_id = ?", runId, "Run does not belong to project");
      if (taskId != null) requireProjectLink(jdbc, org, projectId, "SELECT count(*) FROM forgecore.fc_development_task WHERE organization_id = ? AND id = ? AND project_id = ?", taskId, "Task does not belong to project");
      return jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM forgecore.fc_artifact WHERE organization_id = ? AND project_id = ? AND artifact_key = ?", Integer.class, org, projectId, artifactKey);
    });
      UUID id = UUID.randomUUID(); String safeType = type.apiValue(); String objectKey = "org/" + org + "/project/" + projectId + "/artifact/" + artifactKey.replaceAll("[^A-Za-z0-9._-]", "_") + "/v" + version + "/" + id + "/" + safeFileName(name); StoredObject stored = storage.put(objectKey, bytes, contentType);
      try { return db.inTenant(org, jdbc -> { jdbc.update("INSERT INTO forgecore.fc_artifact(id, organization_id, project_id, requirement_id, run_id, task_id, artifact_key, artifact_type, name, version_no, storage_uri, content_type, file_size_bytes, checksum, metadata, source_node_key, created_by_type, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, 'user', ?)", id, org, projectId, requirementId, runId, taskId, artifactKey, safeType, name, version, stored.storageUri(), contentType, stored.sizeBytes(), stored.checksum(), write(meta), sourceNodeKey, user); outbox(jdbc, org, id, "ArtifactCreated", Map.of("artifactId", id.toString(), "artifactType", safeType, "versionNo", version)); audit(jdbc, org, projectId, user, "artifact.created", "artifact", id, runId, Map.of("artifactType", safeType, "versionNo", version)); return find(jdbc, org, id); }); }
      catch (DataIntegrityViolationException race) { storage.delete(stored.storageUri()); if (attempt == 2) throw race; }
    }
    throw new IllegalStateException("Cannot create artifact version");
  }
  private void requireProjectLink(JdbcTemplate jdbc, UUID org, UUID projectId, String sql, UUID resourceId, String message) { Integer count = jdbc.queryForObject(sql, Integer.class, org, resourceId, projectId); if (count == null || count == 0) throw new IllegalArgumentException(message); }
  public ArtifactContent content(UUID org, UUID id) { ArtifactView a = get(org, id); return new ArtifactContent(a.contentType(), a.name(), storage.get(db.inTenant(org, jdbc -> findRawUri(jdbc, org, id)))); }
  private String findRawUri(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.queryForObject("SELECT storage_uri FROM forgecore.fc_artifact WHERE organization_id = ? AND id = ?", String.class, org, id); }
  private ArtifactView find(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.query("SELECT * FROM forgecore.fc_artifact WHERE organization_id = ? AND id = ?", (rs, row) -> view(rs), org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Artifact not found")); }
  private ArtifactView view(ResultSet rs) throws SQLException { UUID id = rs.getObject("id", UUID.class); UUID projectId = rs.getObject("project_id", UUID.class); String metadataText = rs.getString("metadata"); Map<String,Object> metadata = read(metadataText); return new ArtifactView(id, projectId, rs.getObject("requirement_id", UUID.class), rs.getObject("run_id", UUID.class), rs.getString("artifact_key"), rs.getString("artifact_type"), rs.getString("name"), rs.getInt("version_no"), rs.getString("content_type"), rs.getLong("file_size_bytes"), rs.getString("checksum"), metadata, rs.getString("source_node_key"), "/api/v1/artifacts/" + id + "/content", rs.getTimestamp("created_at").toInstant()); }
  private Map<String,Object> read(String value) { if (value == null || value.isBlank()) return Map.of(); try { return json.readValue(value, MAP); } catch (Exception ex) { throw new IllegalStateException("Invalid artifact metadata", ex); } }
  private String write(Object value) { try { return json.writeValueAsString(value == null ? Map.of() : value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  private static String safeFileName(String value) { if (value == null || value.isBlank()) return "artifact.bin"; return value.replaceAll("[^A-Za-z0-9._-]", "_"); }
  private void outbox(JdbcTemplate jdbc, UUID org, UUID aggregate, String type, Map<String,Object> payload) { jdbc.update("INSERT INTO forgecore.fc_outbox_event(id, organization_id, aggregate_type, aggregate_id, event_type, payload) VALUES (?, ?, 'artifact', ?, ?, ?::jsonb)", UUID.randomUUID(), org, aggregate, type, write(payload)); }
  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID user, String action, String type, UUID id, UUID runId, Map<String,Object> metadata) { jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, run_id, metadata) VALUES (?, ?, 'user', ?, ?, ?, ?, ?, ?::jsonb)", org, project, user, action, type, id, runId, write(metadata)); }
}

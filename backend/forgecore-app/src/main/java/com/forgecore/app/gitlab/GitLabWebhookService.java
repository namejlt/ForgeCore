package com.forgecore.app.gitlab;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.app.secret.SecretResolver;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
@Service
public class GitLabWebhookService {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private final TenantDatabase db; private final ObjectMapper json; private final SecretResolver secrets; private final String secretRef; private final String configuredInstance;
  public GitLabWebhookService(TenantDatabase db, ObjectMapper json, SecretResolver secrets, @Value("${forgecore.integrations.gitlab.webhook-secret-ref:}") String secretRef, @Value("${forgecore.integrations.gitlab.instance-url:}") String configuredInstance) { this.db = db; this.json = json; this.secrets = secrets; this.secretRef = secretRef; this.configuredInstance = configuredInstance == null ? "" : configuredInstance; }
  public WebhookResult receive(String token, String eventType, String eventUuidHeader, String rawBody) {
    if (secretRef.isBlank()) throw new IllegalStateException("GitLab webhook secretRef is not configured");
    String expected = secrets.resolve(secretRef);
    if (token == null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8))) throw new BadCredentialsException("Invalid GitLab webhook token");
    Map<String,Object> payload; try { payload = json.readValue(rawBody, MAP); } catch (Exception ex) { throw new IllegalArgumentException("Invalid webhook JSON"); }
    long gitlabProjectId = asLong(map(payload.get("project")).get("id"));
    if (gitlabProjectId <= 0) gitlabProjectId = asLong(payload.get("project_id"));
    if (gitlabProjectId <= 0) throw new IllegalArgumentException("GitLab project id is required");
    Directory directory = resolveDirectory(gitlabProjectId);
    String type = eventType == null || eventType.isBlank() ? String.valueOf(payload.getOrDefault("object_kind", "unknown")) : eventType;
    String uuid = eventUuidHeader == null || eventUuidHeader.isBlank() ? sha256(type + "|" + rawBody) : eventUuidHeader;
    long finalGitlabProjectId = gitlabProjectId;
    return db.inTenant(directory.organizationId(), jdbc -> {
      UUID newEventId = UUID.randomUUID();
      int inserted = jdbc.update("INSERT INTO forgecore.fc_gitlab_webhook_event(id, organization_id, gitlab_project_id, event_uuid, event_type, payload, status) VALUES (?, ?, ?, ?, ?, ?::jsonb, 'received') ON CONFLICT (organization_id, event_uuid) DO NOTHING", newEventId, directory.organizationId(), finalGitlabProjectId, uuid, type, rawBody);
      UUID eventId = newEventId; boolean duplicate = inserted == 0;
      if (duplicate) {
        List<Map<String,Object>> existing = jdbc.queryForList("SELECT id, status FROM forgecore.fc_gitlab_webhook_event WHERE organization_id = ? AND event_uuid = ?", directory.organizationId(), uuid);
        if (existing.isEmpty()) throw new IllegalStateException("Webhook event disappeared");
        eventId = asUuid(existing.getFirst().get("id"));
        if ("processed".equals(String.valueOf(existing.getFirst().get("status")))) return new WebhookResult(true, true, uuid, type);
        jdbc.update("UPDATE forgecore.fc_gitlab_webhook_event SET status = 'received', error_message = NULL, processed_at = NULL WHERE id = ?", eventId);
      }
      try {
        apply(jdbc, directory, payload);
        jdbc.update("UPDATE forgecore.fc_gitlab_webhook_event SET status = 'processed', processed_at = now(), error_message = NULL WHERE id = ?", eventId);
        return new WebhookResult(true, duplicate, uuid, type);
      } catch (RuntimeException ex) {
        jdbc.update("UPDATE forgecore.fc_gitlab_webhook_event SET status = 'failed', error_message = ?, processed_at = now() WHERE id = ?", truncate(ex.getMessage()), eventId);
        return new WebhookResult(true, duplicate, uuid, type);
      }
    });
  }
  private void apply(JdbcTemplate jdbc, Directory directory, Map<String,Object> payload) {
    String kind = String.valueOf(payload.getOrDefault("object_kind", "")).toLowerCase(Locale.ROOT);
    Map<String,Object> attrs = map(payload.get("object_attributes"));
    if ("merge_request".equals(kind)) applyMergeRequest(jdbc, directory, attrs);
    else if ("pipeline".equals(kind)) applyPipeline(jdbc, directory, attrs);
  }
  private void applyMergeRequest(JdbcTemplate jdbc, Directory directory, Map<String,Object> attrs) {
    long iid = asLong(attrs.get("iid")); String state = String.valueOf(attrs.getOrDefault("state", "opened")).toLowerCase(Locale.ROOT); String source = str(attrs.get("source_branch")); String target = str(attrs.get("target_branch"));
    if (iid <= 0 && (blank(source) || blank(target))) return;
    List<UUID> matches = jdbc.query("SELECT id FROM forgecore.fc_delivery WHERE organization_id = ? AND repository_id = ? AND ((?::bigint IS NOT NULL AND merge_request_iid = ?::bigint) OR (merge_request_iid IS NULL AND source_branch = ? AND target_branch = ?)) ORDER BY CASE WHEN merge_request_iid = ?::bigint THEN 0 ELSE 1 END, created_at DESC LIMIT 1", (rs, row) -> rs.getObject(1, UUID.class), directory.organizationId(), directory.repositoryId(), iid > 0 ? iid : null, iid > 0 ? iid : null, source, target, iid > 0 ? iid : null);
    if (matches.isEmpty()) return;
    UUID id = matches.getFirst();
    jdbc.update("UPDATE forgecore.fc_delivery SET merge_request_iid = COALESCE(?, merge_request_iid), merge_request_url = COALESCE(?, merge_request_url), status = CASE WHEN ? = 'merged' AND status IN ('created','pr_open','pipeline_running') THEN 'ready_for_acceptance' WHEN ? = 'closed' AND status NOT IN ('accepted','release_pending','deployed','rolled_back') THEN 'failed' WHEN ? IN ('opened','reopened') AND status = 'created' THEN 'pr_open' ELSE status END, summary = summary || jsonb_build_object('mergeRequestState', ?), updated_at = now() WHERE organization_id = ? AND id = ?", iid > 0 ? iid : null, str(attrs.get("url")), state, state, state, state, directory.organizationId(), id);
  }
  private void applyPipeline(JdbcTemplate jdbc, Directory directory, Map<String,Object> attrs) {
    long pipelineId = asLong(attrs.get("id")); String state = String.valueOf(attrs.getOrDefault("status", "running")).toLowerCase(Locale.ROOT); String sha = str(attrs.get("sha")); String ref = str(attrs.get("ref"));
    if (pipelineId <= 0 && blank(sha) && blank(ref)) return;
    List<UUID> matches = jdbc.query("SELECT id FROM forgecore.fc_delivery WHERE organization_id = ? AND repository_id = ? AND (pipeline_id = ?::bigint OR (?::text IS NOT NULL AND commit_sha = ?) OR (pipeline_id IS NULL AND source_branch = ?)) ORDER BY CASE WHEN pipeline_id = ?::bigint THEN 0 WHEN commit_sha = ? THEN 1 ELSE 2 END, created_at DESC LIMIT 1", (rs, row) -> rs.getObject(1, UUID.class), directory.organizationId(), directory.repositoryId(), pipelineId, sha, sha, ref, pipelineId, sha);
    if (matches.isEmpty()) return;
    UUID id = matches.getFirst();
    jdbc.update("UPDATE forgecore.fc_delivery SET pipeline_id = COALESCE(?, pipeline_id), pipeline_url = COALESCE(?, pipeline_url), status = CASE WHEN ? = 'success' AND status IN ('created','pr_open','pipeline_running') THEN 'ready_for_acceptance' WHEN ? IN ('failed','canceled') AND status IN ('created','pr_open','pipeline_running') THEN 'failed' WHEN ? IN ('running','pending','preparing','waiting_for_resource','created') AND status IN ('created','pr_open') THEN 'pipeline_running' ELSE status END, summary = summary || jsonb_build_object('pipelineStatus', ?), updated_at = now() WHERE organization_id = ? AND id = ?", pipelineId > 0 ? pipelineId : null, str(attrs.get("url")), state, state, state, state, directory.organizationId(), id);
  }
  private Directory resolveDirectory(long gitlabProjectId) { List<Directory> found = db.jdbc().query("SELECT organization_id, repository_id, gitlab_instance_url FROM forgecore.fc_gitlab_project_directory WHERE gitlab_project_id = ? AND (? = '' OR gitlab_instance_url = ?)", (rs, row) -> new Directory(rs.getObject("organization_id", UUID.class), rs.getObject("repository_id", UUID.class), rs.getString("gitlab_instance_url")), gitlabProjectId, configuredInstance, configuredInstance); if (found.isEmpty()) throw new IllegalArgumentException("GitLab project is not linked to ForgeCore"); if (found.size() > 1) throw new IllegalArgumentException("GitLab project id is ambiguous across instances"); return found.getFirst(); }
  @SuppressWarnings("unchecked") private static Map<String,Object> map(Object value) { if (!(value instanceof Map<?,?> m)) return Map.of(); Map<String,Object> result = new LinkedHashMap<>(); m.forEach((k,v) -> result.put(String.valueOf(k), v)); return result; }
  private static long asLong(Object value) { if (value instanceof Number n) return n.longValue(); try { return value == null ? 0 : Long.parseLong(String.valueOf(value)); } catch (Exception ex) { return 0; } }
  private static String str(Object value) { return value == null ? null : String.valueOf(value); }
  private static UUID asUuid(Object value) { return value instanceof UUID id ? id : UUID.fromString(String.valueOf(value)); }
  private static boolean blank(String value) { return value == null || value.isBlank(); }
  private static String truncate(String value) { return value == null ? null : value.substring(0, Math.min(2000, value.length())); }
  private static String sha256(String value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); } catch (Exception ex) { throw new IllegalStateException(ex); } }
  private record Directory(UUID organizationId, UUID repositoryId, String instanceUrl) {}
}

package com.forgecore.app.quality;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
@Service
public class CodeReviewService {
  private final TenantDatabase db; private final ObjectMapper json;
  public CodeReviewService(TenantDatabase db, ObjectMapper json) { this.db = db; this.json = json; }
  public List<CodeReviewView> list(UUID org, UUID projectId, String status) {
    return db.inTenant(org, jdbc -> {
      StringBuilder sql = new StringBuilder("SELECT * FROM forgecore.fc_code_review WHERE organization_id = ?"); List<Object> args = new ArrayList<>(); args.add(org);
      if (projectId != null) { sql.append(" AND project_id = ?"); args.add(projectId); }
      if (status != null && !status.isBlank()) { sql.append(" AND status = ?"); args.add(status); }
      sql.append(" ORDER BY created_at DESC");
      return jdbc.query(sql.toString(), (rs, row) -> view(rs), args.toArray());
    });
  }
  public CodeReviewView create(UUID org, UUID user, CreateReview request) {
    if (request == null || request.projectId() == null || request.reviewerUserId() == null) throw new IllegalArgumentException("projectId and reviewerUserId are required");
    if (request.reviewerUserId().equals(request.implementerUserId())) throw new IllegalArgumentException("Reviewer must be independent from implementer");
    return db.inTenant(org, jdbc -> {
      requireProject(jdbc, org, request.projectId());
      requireProjectMember(jdbc, org, request.projectId(), request.reviewerUserId(), "Reviewer must be an active project member");
      if (request.implementerUserId() != null) requireProjectMember(jdbc, org, request.projectId(), request.implementerUserId(), "Implementer must be an active project member");
      if (request.runId() != null) requireLinked(jdbc, "SELECT count(*) FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ? AND project_id = ?", org, request.runId(), request.projectId(), "Run does not belong to project");
      if (request.taskId() != null) requireLinked(jdbc, "SELECT count(*) FROM forgecore.fc_development_task WHERE organization_id = ? AND id = ? AND project_id = ?", org, request.taskId(), request.projectId(), "Task does not belong to project");
      if (request.deliveryId() != null) requireLinked(jdbc, "SELECT count(*) FROM forgecore.fc_delivery WHERE organization_id = ? AND id = ? AND project_id = ?", org, request.deliveryId(), request.projectId(), "Delivery does not belong to project");
      UUID id = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_code_review(id, organization_id, project_id, run_id, task_id, delivery_id, implementer_user_id, reviewer_user_id, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'pending')", id, org, request.projectId(), request.runId(), request.taskId(), request.deliveryId(), request.implementerUserId(), request.reviewerUserId());
      outbox(jdbc, org, id, "CodeReviewRequested", Map.of("reviewId", id.toString(), "reviewerUserId", request.reviewerUserId().toString()));
      audit(jdbc, org, request.projectId(), user, "code_review.requested", id, request.runId(), Map.of("reviewerUserId", request.reviewerUserId().toString()));
      return find(jdbc, org, id);
    });
  }
  public CodeReviewView decide(UUID org, UUID user, UUID reviewId, Decide request) {
    if (request == null || !Set.of("approved","changes_requested","rejected").contains(request.status())) throw new IllegalArgumentException("Invalid review status");
    return db.inTenant(org, jdbc -> {
      CodeReviewView current = find(jdbc, org, reviewId);
      if (!"pending".equals(current.status())) throw new IllegalArgumentException("Code review is no longer pending");
      if (!user.equals(current.reviewerUserId())) throw new AccessDeniedException("Only assigned reviewer can decide");
      int updated = jdbc.update("UPDATE forgecore.fc_code_review SET status = ?, comment = ?, reviewed_at = now() WHERE organization_id = ? AND id = ? AND status = 'pending'", request.status(), request.comment(), org, reviewId);
      if (updated == 0) throw new IllegalStateException("Code review changed concurrently");
      outbox(jdbc, org, reviewId, "CodeReviewDecided", Map.of("reviewId", reviewId.toString(), "status", request.status()));
      audit(jdbc, org, current.projectId(), user, "code_review." + request.status(), reviewId, current.runId(), Map.of("comment", request.comment() == null ? "" : request.comment()));
      return find(jdbc, org, reviewId);
    });
  }
  private void requireProject(JdbcTemplate jdbc, UUID org, UUID projectId) { Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, projectId); if (count == null || count == 0) throw new IllegalArgumentException("Project not found"); }
  private void requireProjectMember(JdbcTemplate jdbc, UUID org, UUID projectId, UUID userId, String message) { Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project_member pm JOIN forgecore.fc_user u ON u.id = pm.user_id AND u.organization_id = pm.organization_id WHERE pm.organization_id = ? AND pm.project_id = ? AND pm.user_id = ? AND u.status = 'active'", Integer.class, org, projectId, userId); if (count == null || count == 0) throw new IllegalArgumentException(message); }
  private void requireLinked(JdbcTemplate jdbc, String sql, UUID org, UUID resourceId, UUID projectId, String message) { Integer count = jdbc.queryForObject(sql, Integer.class, org, resourceId, projectId); if (count == null || count == 0) throw new IllegalArgumentException(message); }
  private CodeReviewView find(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.query("SELECT * FROM forgecore.fc_code_review WHERE organization_id = ? AND id = ?", (rs, row) -> view(rs), org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Code review not found")); }
  private CodeReviewView view(ResultSet rs) throws SQLException { java.sql.Timestamp reviewed = rs.getTimestamp("reviewed_at"); return new CodeReviewView(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getObject("run_id", UUID.class), rs.getObject("task_id", UUID.class), rs.getObject("delivery_id", UUID.class), rs.getObject("implementer_user_id", UUID.class), rs.getObject("reviewer_user_id", UUID.class), rs.getString("status"), rs.getString("comment"), reviewed == null ? null : reviewed.toInstant(), rs.getTimestamp("created_at").toInstant()); }
  private void outbox(JdbcTemplate jdbc, UUID org, UUID aggregate, String type, Map<String,Object> payload) { jdbc.update("INSERT INTO forgecore.fc_outbox_event(id, organization_id, aggregate_type, aggregate_id, event_type, payload) VALUES (?, ?, 'code_review', ?, ?, ?::jsonb)", UUID.randomUUID(), org, aggregate, type, write(payload)); }
  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID user, String action, UUID id, UUID runId, Map<String,Object> metadata) { jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, run_id, metadata) VALUES (?, ?, 'user', ?, ?, 'code_review', ?, ?, ?::jsonb)", org, project, user, action, id, runId, write(metadata)); }
  private String write(Object value) { try { return json.writeValueAsString(value == null ? Map.of() : value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  public record CodeReviewView(UUID id, UUID projectId, UUID runId, UUID taskId, UUID deliveryId, UUID implementerUserId, UUID reviewerUserId, String status, String comment, Instant reviewedAt, Instant createdAt) {}
  public record CreateReview(UUID projectId, UUID runId, UUID taskId, UUID deliveryId, UUID implementerUserId, UUID reviewerUserId) {}
  public record Decide(String status, String comment) {}
}

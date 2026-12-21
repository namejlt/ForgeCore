package com.forgecore.app.governance;
import com.forgecore.app.persistence.TenantDatabase;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class GovernanceService {
  private final TenantDatabase db; public GovernanceService(TenantDatabase db) { this.db = db; }
  public List<NotificationView> notifications(UUID org, UUID user, boolean unreadOnly) { return db.inTenant(org, jdbc -> jdbc.query("SELECT id, notification_type, title, body, resource_type, resource_id, read_at, created_at FROM forgecore.fc_notification WHERE organization_id = ? AND user_id = ? AND (? = false OR read_at IS NULL) ORDER BY created_at DESC", (rs, row) -> new NotificationView(rs.getObject("id", UUID.class), rs.getString("notification_type"), rs.getString("title"), rs.getString("body"), rs.getString("resource_type"), rs.getString("resource_id"), rs.getTimestamp("read_at") == null ? null : rs.getTimestamp("read_at").toInstant(), rs.getTimestamp("created_at").toInstant()), org, user, unreadOnly)); }
  public NotificationView markRead(UUID org, UUID user, UUID notificationId) { return db.inTenant(org, jdbc -> { int updated = jdbc.update("UPDATE forgecore.fc_notification SET read_at = COALESCE(read_at, now()) WHERE organization_id = ? AND user_id = ? AND id = ?", org, user, notificationId); if (updated == 0) throw new IllegalArgumentException("Notification not found"); return jdbc.query("SELECT id, notification_type, title, body, resource_type, resource_id, read_at, created_at FROM forgecore.fc_notification WHERE organization_id = ? AND id = ?", (rs, row) -> new NotificationView(rs.getObject("id", UUID.class), rs.getString("notification_type"), rs.getString("title"), rs.getString("body"), rs.getString("resource_type"), rs.getString("resource_id"), rs.getTimestamp("read_at") == null ? null : rs.getTimestamp("read_at").toInstant(), rs.getTimestamp("created_at").toInstant()), org, notificationId).getFirst(); }); }
  public void notify(UUID org, UUID user, String type, String title, String body, String resourceType, String resourceId) { db.inTenant(org, jdbc -> { jdbc.update("INSERT INTO forgecore.fc_notification(id, organization_id, user_id, notification_type, title, body, resource_type, resource_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID(), org, user, type, title, body, resourceType, resourceId); return null; }); }
  public List<AuditEventView> auditEvents(UUID org, UUID projectId, UUID runId, String action, int limit) {
    int safeLimit = Math.max(1, Math.min(limit, 500));
    return db.inTenant(org, jdbc -> {
      StringBuilder sql = new StringBuilder("SELECT id, project_id, actor_type, actor_id, action, resource_type, resource_id, run_id, correlation_id, source_ip, occurred_at FROM forgecore.fc_audit_event WHERE organization_id = ?");
      List<Object> args = new ArrayList<>(); args.add(org);
      if (projectId != null) { sql.append(" AND project_id = ?"); args.add(projectId); }
      if (runId != null) { sql.append(" AND run_id = ?"); args.add(runId); }
      if (action != null && !action.isBlank()) { sql.append(" AND action = ?"); args.add(action); }
      sql.append(" ORDER BY occurred_at DESC LIMIT ?"); args.add(safeLimit);
      return jdbc.query(sql.toString(), (rs, row) -> new AuditEventView(rs.getObject("id", Long.class), rs.getObject("project_id", UUID.class), rs.getString("actor_type"), rs.getString("actor_id"), rs.getString("action"), rs.getString("resource_type"), rs.getString("resource_id"), rs.getObject("run_id", UUID.class), rs.getString("correlation_id"), rs.getString("source_ip"), rs.getTimestamp("occurred_at").toInstant()), args.toArray());
    });
  }
  public CostSummary cost(UUID org, UUID projectId, Instant from, Instant to) {
    Instant end = to == null ? Instant.now() : to; Instant start = from == null ? end.minusSeconds(30L * 24 * 3600) : from;
    return db.inTenant(org, jdbc -> {
      StringBuilder sql = new StringBuilder("SELECT provider_code, model_code, COALESCE(SUM(input_tokens),0) AS input_tokens, COALESCE(SUM(output_tokens),0) AS output_tokens, COALESCE(SUM(cost_amount),0) AS cost_amount, COUNT(*) AS calls FROM forgecore.fc_model_usage WHERE organization_id = ? AND created_at >= ? AND created_at <= ?");
      List<Object> args = new ArrayList<>(); args.add(org); args.add(java.sql.Timestamp.from(start)); args.add(java.sql.Timestamp.from(end));
      if (projectId != null) { sql.append(" AND project_id = ?"); args.add(projectId); }
      sql.append(" GROUP BY provider_code, model_code ORDER BY cost_amount DESC");
      List<CostRow> rows = jdbc.query(sql.toString(), (rs, row) -> new CostRow(rs.getString("provider_code"), rs.getString("model_code"), rs.getLong("input_tokens"), rs.getLong("output_tokens"), rs.getBigDecimal("cost_amount"), rs.getLong("calls")), args.toArray());
      return new CostSummary(start, end, rows.stream().map(CostRow::costAmount).filter(Objects::nonNull).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add), rows);
    });
  }
  public ThroughputSummary throughput(UUID org, UUID projectId, Instant from, Instant to) {
    Instant end = to == null ? Instant.now() : to; Instant start = from == null ? end.minusSeconds(30L * 24 * 3600) : from;
    return db.inTenant(org, jdbc -> {
      List<Object> args = new ArrayList<>(); args.add(org); args.add(java.sql.Timestamp.from(start)); args.add(java.sql.Timestamp.from(end));
      String filter = projectId == null ? "" : " AND project_id = ?";
      if (projectId != null) args.add(projectId);
      List<StatusCount> statuses = jdbc.query("SELECT status, COUNT(*) AS amount FROM forgecore.fc_workflow_run WHERE organization_id = ? AND created_at >= ? AND created_at <= ?" + filter + " GROUP BY status", (rs, row) -> new StatusCount(rs.getString("status"), rs.getLong("amount")), args.toArray());
      Double avgSeconds = jdbc.queryForObject("SELECT COALESCE(AVG(EXTRACT(EPOCH FROM (completed_at - started_at))),0) FROM forgecore.fc_workflow_run WHERE organization_id = ? AND status = 'completed' AND created_at >= ? AND created_at <= ?" + filter, Double.class, args.toArray());
      return new ThroughputSummary(start, end, statuses, avgSeconds == null ? 0 : avgSeconds);
    });
  }
  public record NotificationView(UUID id, String notificationType, String title, String body, String resourceType, String resourceId, Instant readAt, Instant createdAt) {}
  public record AuditEventView(Long id, UUID projectId, String actorType, String actorId, String action, String resourceType, String resourceId, UUID runId, String correlationId, String sourceIp, Instant occurredAt) {}
  public record CostRow(String providerCode, String modelCode, long inputTokens, long outputTokens, java.math.BigDecimal costAmount, long calls) {}
  public record CostSummary(Instant from, Instant to, java.math.BigDecimal totalCost, List<CostRow> rows) {}
  public record StatusCount(String status, long count) {}
  public record ThroughputSummary(Instant from, Instant to, List<StatusCount> statuses, double averageCompletedSeconds) {}
}

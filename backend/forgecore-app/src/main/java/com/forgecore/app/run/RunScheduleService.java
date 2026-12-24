package com.forgecore.app.run;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.common.ApiMaps;
import com.forgecore.app.persistence.TenantDatabase;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;

@Service
public class RunScheduleService {
  private static final Logger log = LoggerFactory.getLogger(RunScheduleService.class);
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private static final TypeReference<List<UUID>> UUID_LIST = new TypeReference<>() {};
  private final TenantDatabase db;
  private final ObjectMapper json;
  private final RunService runs;

  public RunScheduleService(TenantDatabase db, ObjectMapper json, RunService runs) {
    this.db = db;
    this.json = json;
    this.runs = runs;
  }

  public List<Map<String,Object>> list(UUID org, UUID projectId) {
    return db.inTenant(org, jdbc -> ApiMaps.camel(jdbc.queryForList("""
        SELECT id, project_id, workflow_version_id, requirement_id, name, cron_expression, timezone,
               input_snapshot::text AS input_snapshot, selected_repositories::text AS selected_repositories,
               enabled, next_run_at, last_run_at, last_run_id, created_at, updated_at
        FROM forgecore.fc_run_schedule
        WHERE organization_id = ? AND (?::uuid IS NULL OR project_id = ?)
        ORDER BY created_at DESC
        """, org, projectId, projectId)));
  }

  public Map<String,Object> create(UUID org, UUID user, CreateSchedule request) {
    if (request == null || request.projectId() == null || request.workflowVersionId() == null || blank(request.name()) || blank(request.cronExpression())) {
      throw new IllegalArgumentException("projectId, workflowVersionId, name and cronExpression are required");
    }
    String timezone = blank(request.timezone()) ? "Asia/Shanghai" : request.timezone().trim();
    ZoneId zone;
    String cron;
    Instant next;
    try {
      zone = ZoneId.of(timezone);
      cron = normalizeCron(request.cronExpression());
      next = nextRun(cron, zone, Instant.now());
    } catch (Exception ex) {
      throw new IllegalArgumentException("Invalid cron expression or timezone: " + ex.getMessage(), ex);
    }
    return db.inTenant(org, jdbc -> {
      requireProject(jdbc, org, request.projectId());
      validateWorkflowVersion(jdbc, org, request.projectId(), request.workflowVersionId());
      if (request.requirementId() != null) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_requirement WHERE organization_id = ? AND project_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, request.projectId(), request.requirementId());
        if (count == null || count == 0) throw new IllegalArgumentException("Requirement does not belong to project");
      }
      List<UUID> repositories = request.selectedRepositories() == null ? List.of() : request.selectedRepositories().stream().filter(java.util.Objects::nonNull).distinct().toList();
      for (UUID repositoryId : repositories) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project_repository pr JOIN forgecore.fc_repository r ON r.id = pr.repository_id AND r.organization_id = pr.organization_id WHERE pr.organization_id = ? AND pr.project_id = ? AND pr.repository_id = ? AND r.status = 'active'", Integer.class, org, request.projectId(), repositoryId);
        if (count == null || count == 0) throw new IllegalArgumentException("Repository does not belong to project: " + repositoryId);
      }
      UUID id = UUID.randomUUID();
      boolean enabled = request.enabled() == null || request.enabled();
      jdbc.update("""
          INSERT INTO forgecore.fc_run_schedule(id, organization_id, project_id, workflow_version_id, requirement_id, name,
              cron_expression, timezone, input_snapshot, selected_repositories, enabled, next_run_at, created_by)
          VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?)
          """, id, org, request.projectId(), request.workflowVersionId(), request.requirementId(), request.name().trim(),
          cron, timezone, write(request.input() == null ? Map.of() : request.input()), write(repositories), enabled, java.sql.Timestamp.from(next), user);
      audit(jdbc, org, request.projectId(), user, "run.schedule.created", id, Map.of("cron", cron, "timezone", timezone));
      return view(find(jdbc, org, id));
    });
  }

  public Map<String,Object> setEnabled(UUID org, UUID user, UUID scheduleId, boolean enabled) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> current = find(jdbc, org, scheduleId);
      Instant next = now();
      if (enabled) next = nextRun(String.valueOf(current.get("cron_expression")), ZoneId.of(String.valueOf(current.get("timezone"))), Instant.now());
      jdbc.update("UPDATE forgecore.fc_run_schedule SET enabled = ?, next_run_at = ?, updated_at = now() WHERE organization_id = ? AND id = ?", enabled, java.sql.Timestamp.from(next), org, scheduleId);
      audit(jdbc, org, asUuid(current.get("project_id")), user, enabled ? "run.schedule.enabled" : "run.schedule.disabled", scheduleId, Map.of());
      return view(find(jdbc, org, scheduleId));
    });
  }

  public void delete(UUID org, UUID user, UUID scheduleId) {
    db.inTenant(org, jdbc -> {
      Map<String,Object> current = find(jdbc, org, scheduleId);
      jdbc.update("DELETE FROM forgecore.fc_run_schedule WHERE organization_id = ? AND id = ?", org, scheduleId);
      audit(jdbc, org, asUuid(current.get("project_id")), user, "run.schedule.deleted", scheduleId, Map.of());
      return null;
    });
  }

  public Map<String,Object> trigger(UUID org, UUID user, UUID scheduleId) {
    Map<String,Object> schedule = db.inTenant(org, jdbc -> find(jdbc, org, scheduleId));
    UUID actor = user == null ? asUuid(schedule.get("created_by")) : user;
    UUID runId = runNow(org, actor, schedule);
    db.inTenant(org, jdbc -> {
      jdbc.update("UPDATE forgecore.fc_run_schedule SET last_run_at = now(), last_run_id = ?, updated_at = now() WHERE organization_id = ? AND id = ?", runId, org, scheduleId);
      audit(jdbc, org, asUuid(schedule.get("project_id")), actor, "run.schedule.triggered", scheduleId, Map.of("runId", runId.toString()));
      return null;
    });
    return runs.get(org, runId);
  }

  public void poll() {
    List<UUID> organizations;
    try {
      organizations = db.jdbc().query("SELECT organization_id FROM forgecore.fc_organization_directory WHERE status = 'active'", (rs, row) -> rs.getObject(1, UUID.class));
    } catch (Exception ex) {
      log.debug("Run schedule poll skipped: {}", ex.getMessage());
      return;
    }
    for (UUID org : organizations) {
      List<Map<String,Object>> due;
      try { due = claimDue(org); }
      catch (Exception ex) { log.warn("Cannot claim due run schedules for organization {}: {}", org, ex.getMessage()); continue; }
      for (Map<String,Object> schedule : due) {
        UUID scheduleId = asUuid(schedule.get("id"));
        try {
          UUID actor = asUuid(schedule.get("created_by"));
          UUID runId = runNow(org, actor, schedule);
          db.inTenant(org, jdbc -> {
            jdbc.update("UPDATE forgecore.fc_run_schedule SET last_run_id = ?, updated_at = now() WHERE organization_id = ? AND id = ?", runId, org, scheduleId);
            audit(jdbc, org, asUuid(schedule.get("project_id")), actor, "run.schedule.fired", scheduleId, Map.of("runId", runId.toString()));
            return null;
          });
        } catch (Exception ex) {
          log.warn("Run schedule {} failed to create a run: {}", scheduleId, ex.getMessage());
        }
      }
    }
  }

  private List<Map<String,Object>> claimDue(UUID org) {
    return db.inTenant(org, jdbc -> {
      List<Map<String,Object>> due = jdbc.queryForList("""
          SELECT id, organization_id, project_id, workflow_version_id, requirement_id, name, cron_expression, timezone,
                 input_snapshot::text AS input_snapshot, selected_repositories::text AS selected_repositories,
                 enabled, next_run_at, last_run_at, last_run_id, created_by, created_at, updated_at
          FROM forgecore.fc_run_schedule
          WHERE organization_id = ? AND enabled = true AND next_run_at <= now()
          ORDER BY next_run_at LIMIT 20 FOR UPDATE SKIP LOCKED
          """, org);
      Instant now = Instant.now();
      for (Map<String,Object> row : due) {
        UUID id = asUuid(row.get("id"));
        Instant next = nextRun(String.valueOf(row.get("cron_expression")), ZoneId.of(String.valueOf(row.get("timezone"))), now);
        jdbc.update("UPDATE forgecore.fc_run_schedule SET next_run_at = ?, last_run_at = now(), updated_at = now() WHERE organization_id = ? AND id = ?", java.sql.Timestamp.from(next), org, id);
      }
      return due;
    });
  }

  private UUID runNow(UUID org, UUID actor, Map<String,Object> schedule) {
    UUID projectId = asUuid(schedule.get("project_id"));
    UUID versionId = asUuid(schedule.get("workflow_version_id"));
    UUID requirementId = asUuid(schedule.get("requirement_id"));
    Map<String,Object> input = readMap(String.valueOf(schedule.getOrDefault("input_snapshot", "{}")));
    List<UUID> repositories;
    try { repositories = json.readValue(String.valueOf(schedule.getOrDefault("selected_repositories", "[]")), UUID_LIST); }
    catch (Exception ex) { repositories = List.of(); }
    String name = String.valueOf(schedule.getOrDefault("name", "定时流程"));
    Map<String,Object> created = runs.create(org, actor, new RunService.CreateRun(projectId, versionId, requirementId, name + " · 定时运行", input, repositories));
    return asUuid(created.get("id"));
  }

  private void validateWorkflowVersion(JdbcTemplate jdbc, UUID org, UUID projectId, UUID versionId) {
    List<Map<String,Object>> rows = jdbc.queryForList("""
        SELECT v.status, w.project_id FROM forgecore.fc_workflow_version v
        JOIN forgecore.fc_workflow_definition w ON w.id = v.workflow_id AND w.organization_id = v.organization_id
        WHERE v.organization_id = ? AND v.id = ?
        """, org, versionId);
    if (rows.isEmpty()) throw new IllegalArgumentException("Workflow version not found");
    Map<String,Object> row = rows.getFirst();
    if (!"published".equals(String.valueOf(row.get("status")))) throw new IllegalArgumentException("Workflow version must be published");
    UUID workflowProject = asUuid(row.get("project_id"));
    if (workflowProject != null && !workflowProject.equals(projectId)) throw new IllegalArgumentException("Workflow belongs to another project");
  }

  private void requireProject(JdbcTemplate jdbc, UUID org, UUID projectId) {
    Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, projectId);
    if (count == null || count == 0) throw new IllegalArgumentException("Project not found");
  }

  private Map<String,Object> find(JdbcTemplate jdbc, UUID org, UUID scheduleId) {
    return jdbc.queryForList("""
        SELECT id, organization_id, project_id, workflow_version_id, requirement_id, name, cron_expression, timezone,
               input_snapshot::text AS input_snapshot, selected_repositories::text AS selected_repositories,
               enabled, next_run_at, last_run_at, last_run_id, created_by, created_at, updated_at
        FROM forgecore.fc_run_schedule WHERE organization_id = ? AND id = ?
        """, org, scheduleId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Run schedule not found"));
  }

  private Map<String,Object> view(Map<String,Object> raw) {
    Map<String,Object> out = ApiMaps.camel(raw);
    out.put("input", readMap(String.valueOf(raw.getOrDefault("input_snapshot", "{}"))));
    try { out.put("selectedRepositories", json.readValue(String.valueOf(raw.getOrDefault("selected_repositories", "[]")), UUID_LIST)); }
    catch (Exception ex) { out.put("selectedRepositories", List.of()); }
    return out;
  }

  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID user, String action, UUID id, Map<String,Object> metadata) {
    jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, ?, 'user', ?, ?, 'run_schedule', ?, ?::jsonb)", org, project, user, action, id, write(metadata));
  }

  private static String normalizeCron(String value) {
    String[] parts = value.trim().split("\\s+");
    String normalized = parts.length == 5 ? "0 " + value.trim() : value.trim();
    if (parts.length < 5 || parts.length > 6) throw new IllegalArgumentException("Cron must contain 5 or 6 fields");
    CronExpression.parse(normalized);
    return normalized;
  }

  private static Instant nextRun(String cron, ZoneId zone, Instant after) {
    ZonedDateTime next = CronExpression.parse(cron).next(ZonedDateTime.ofInstant(after, zone));
    if (next == null) throw new IllegalArgumentException("Cron expression has no future execution time");
    return next.toInstant();
  }

  private Map<String,Object> readMap(String value) {
    try { return json.readValue(value == null || value.isBlank() ? "{}" : value, MAP); }
    catch (Exception ex) { return new LinkedHashMap<>(); }
  }

  private String write(Object value) {
    try { return json.writeValueAsString(value == null ? Map.of() : value); }
    catch (Exception ex) { throw new IllegalArgumentException(ex); }
  }

  private static UUID asUuid(Object value) { return value instanceof UUID id ? id : null; }
  private static boolean blank(String value) { return value == null || value.isBlank(); }
  private static Instant now() { return Instant.now(); }

  public record CreateSchedule(UUID projectId, UUID workflowVersionId, UUID requirementId, String name, String cronExpression,
                               String timezone, Map<String,Object> input, List<UUID> selectedRepositories, Boolean enabled) {}
}

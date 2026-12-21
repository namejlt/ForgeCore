package com.forgecore.app.task;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.domain.task.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class DevelopmentTaskService {
  private static final TypeReference<List<Object>> LIST = new TypeReference<>() {}; private final TenantDatabase db; private final ObjectMapper json;
  public DevelopmentTaskService(TenantDatabase db, ObjectMapper json) { this.db = db; this.json = json; }
  public List<DevelopmentTaskView> list(UUID org, UUID projectId, String status) { return listVisible(org, null, true, projectId, status); }
  public List<DevelopmentTaskView> listVisible(UUID org, UUID userId, boolean admin, UUID projectId, String status) {
    return db.inTenant(org, jdbc -> {
      StringBuilder sql = new StringBuilder("SELECT t.*, COALESCE(array_agg(d.depends_on_task_id::text) FILTER (WHERE d.depends_on_task_id IS NOT NULL), '{}') AS dependency_ids FROM forgecore.fc_development_task t LEFT JOIN forgecore.fc_task_dependency d ON d.task_id = t.id AND d.organization_id = t.organization_id WHERE t.organization_id = ?");
      List<Object> args = new ArrayList<>(); args.add(org);
      if (projectId != null) { sql.append(" AND t.project_id = ?"); args.add(projectId); }
      if (status != null && !status.isBlank()) { sql.append(" AND t.status = ?"); args.add(status); }
      if (!admin) { sql.append(" AND EXISTS (SELECT 1 FROM forgecore.fc_project_member m WHERE m.organization_id = t.organization_id AND m.project_id = t.project_id AND m.user_id = ?)"); args.add(userId); }
      sql.append(" GROUP BY t.id ORDER BY t.created_at");
      return jdbc.query(sql.toString(), (rs, row) -> view(rs, jdbc), args.toArray());
    });
  }
  public DevelopmentTaskView get(UUID org, UUID taskId) { return db.inTenant(org, jdbc -> find(jdbc, org, taskId)); }
  public List<DevelopmentTaskView> createPlan(UUID org, UUID user, UUID projectId, UUID requirementId, List<TaskRequest> tasks) {
    if (projectId == null || tasks == null || tasks.isEmpty()) throw new IllegalArgumentException("projectId and tasks are required");
    TaskDagReport report = TaskDagValidator.validate(tasks.stream().map(t -> new DevelopmentTaskNode(t.taskKey(), t.dependencies(), t.repositoryId())).toList());
    if (!report.valid()) throw new IllegalArgumentException(String.join("; ", report.errors()));
    return db.inTenant(org, jdbc -> {
      Integer exists = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, projectId);
      if (exists == null || exists == 0) throw new IllegalArgumentException("Project not found");
      if (requirementId != null) {
        Integer req = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_requirement WHERE organization_id = ? AND id = ? AND project_id = ? AND deleted_at IS NULL", Integer.class, org, requirementId, projectId);
        if (req == null || req == 0) throw new IllegalArgumentException("Requirement does not belong to project");
      }
      for (TaskRequest task : tasks) validate(jdbc, org, projectId, task);
      Map<String,UUID> ids = new LinkedHashMap<>();
      for (TaskRequest task : tasks) {
        UUID id = UUID.randomUUID(); ids.put(task.taskKey(), id);
        jdbc.update("INSERT INTO forgecore.fc_development_task(id, organization_id, project_id, requirement_id, task_key, title, description, task_type, status, priority, input_artifacts, output_artifacts, acceptance_criteria, assigned_agent_id, repository_id, target_branch, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'pending', ?, ?::jsonb, '[]'::jsonb, ?::jsonb, ?, ?, ?, ?)", id, org, projectId, requirementId, task.taskKey(), task.title(), task.description(), task.taskType(), task.priority() == null || task.priority().isBlank() ? "medium" : task.priority(), write(task.inputArtifacts()), write(task.acceptanceCriteria()), task.assignedAgentId(), task.repositoryId(), task.targetBranch(), user);
      }
      for (TaskRequest task : tasks) for (String dep : task.dependencies() == null ? List.<String>of() : task.dependencies()) jdbc.update("INSERT INTO forgecore.fc_task_dependency(organization_id, task_id, depends_on_task_id) VALUES (?, ?, ?)", org, ids.get(task.taskKey()), ids.get(dep));
      outbox(jdbc, org, projectId, "DevelopmentPlanCreated", Map.of("projectId", projectId.toString(), "taskCount", tasks.size()));
      return tasks.stream().map(task -> find(jdbc, org, ids.get(task.taskKey()))).toList();
    });
  }
  public DevelopmentTaskView retry(UUID org, UUID user, UUID taskId) {
    return db.inTenant(org, jdbc -> {
      DevelopmentTaskView current = find(jdbc, org, taskId);
      if (!Set.of("blocked", "pending", "ready", "failed").contains(current.status())) throw new IllegalArgumentException("Only pending, ready, failed or blocked tasks can be retried");
      jdbc.update("UPDATE forgecore.fc_development_task SET status = 'pending', updated_at = now() WHERE organization_id = ? AND id = ?", org, taskId);
      outbox(jdbc, org, current.projectId(), "DevelopmentTaskRetried", Map.of("taskId", taskId.toString()));
      audit(jdbc, org, current.projectId(), user, "development_task.retried", taskId);
      return find(jdbc, org, taskId);
    });
  }
  private void validate(JdbcTemplate jdbc, UUID org, UUID projectId, TaskRequest task) {
    if (task.taskKey() == null || task.taskKey().isBlank() || task.title() == null || task.title().isBlank()) throw new IllegalArgumentException("Task key and title are required");
    if (!List.of("frontend","backend","database","integration","devops","test","documentation","other").contains(task.taskType())) throw new IllegalArgumentException("Unsupported taskType: " + task.taskType());
    String priority = task.priority() == null || task.priority().isBlank() ? "medium" : task.priority();
    if (!List.of("critical","high","medium","low").contains(priority)) throw new IllegalArgumentException("Unsupported priority");
    if (task.repositoryId() != null) {
      Integer repoCount = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project_repository pr JOIN forgecore.fc_repository r ON r.id = pr.repository_id AND r.organization_id = pr.organization_id WHERE pr.organization_id = ? AND pr.project_id = ? AND pr.repository_id = ? AND r.status = 'active'", Integer.class, org, projectId, task.repositoryId());
      if (repoCount == null || repoCount == 0) throw new IllegalArgumentException("Repository does not belong to project");
    }
    if (task.assignedAgentId() != null) {
      List<UUID> agentProjects = jdbc.query("SELECT project_id FROM forgecore.fc_agent_definition WHERE organization_id = ? AND id = ?", (rs, row) -> rs.getObject(1, UUID.class), org, task.assignedAgentId());
      if (agentProjects.isEmpty()) throw new IllegalArgumentException("Agent not found");
      UUID agentProject = agentProjects.getFirst();
      if (agentProject != null && !agentProject.equals(projectId)) throw new IllegalArgumentException("Agent belongs to another project");
    }
  }
  private DevelopmentTaskView find(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.query("SELECT t.*, COALESCE(array_agg(d.depends_on_task_id::text) FILTER (WHERE d.depends_on_task_id IS NOT NULL), '{}') AS dependency_ids FROM forgecore.fc_development_task t LEFT JOIN forgecore.fc_task_dependency d ON d.task_id = t.id AND d.organization_id = t.organization_id WHERE t.organization_id = ? AND t.id = ? GROUP BY t.id", (rs, row) -> view(rs, jdbc), org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Development task not found")); }
  private DevelopmentTaskView view(ResultSet rs, JdbcTemplate jdbc) throws SQLException {
    UUID taskId = rs.getObject("id", UUID.class); UUID org = rs.getObject("organization_id", UUID.class);
    String[] dependencyIds = (String[]) rs.getArray("dependency_ids").getArray(); List<String> keys = new ArrayList<>();
    for (String dependencyId : dependencyIds) jdbc.query("SELECT task_key FROM forgecore.fc_development_task WHERE organization_id = ? AND id = ?::uuid", (row) -> { keys.add(row.getString(1)); }, org, dependencyId);
    keys.sort(String::compareTo);
    return new DevelopmentTaskView(taskId, rs.getObject("project_id", UUID.class), rs.getObject("requirement_id", UUID.class), rs.getObject("run_id", UUID.class), rs.getString("task_key"), rs.getString("title"), rs.getString("description"), rs.getString("task_type"), rs.getString("status"), rs.getString("priority"), keys, readList(rs.getString("input_artifacts")), readList(rs.getString("output_artifacts")), readList(rs.getString("acceptance_criteria")), rs.getObject("assigned_agent_id", UUID.class), rs.getObject("repository_id", UUID.class), rs.getString("target_branch"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
  }
  private List<Object> readList(String value) { try { return value == null ? List.of() : json.readValue(value, LIST); } catch (Exception ex) { throw new IllegalStateException(ex); } }
  private String write(Object value) { try { return json.writeValueAsString(value == null ? List.of() : value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  private void outbox(JdbcTemplate jdbc, UUID org, UUID aggregate, String type, Map<String,Object> payload) { jdbc.update("INSERT INTO forgecore.fc_outbox_event(id, organization_id, aggregate_type, aggregate_id, event_type, payload) VALUES (?, ?, 'development_task', ?, ?, ?::jsonb)", UUID.randomUUID(), org, aggregate, type, write(payload)); }
  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID user, String action, UUID id) { jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, metadata) VALUES (?, ?, 'user', ?, ?, 'development_task', ?, '{}'::jsonb)", org, project, user, action, id); }
  public record TaskRequest(String taskKey, String title, String description, String taskType, String priority, List<String> dependencies, List<Object> inputArtifacts, List<Object> acceptanceCriteria, UUID assignedAgentId, UUID repositoryId, String targetBranch) {}
  public record CreatePlan(UUID projectId, UUID requirementId, List<TaskRequest> tasks) {}
}

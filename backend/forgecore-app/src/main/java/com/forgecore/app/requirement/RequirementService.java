package com.forgecore.app.requirement;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.app.run.RunService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class RequirementService {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private static final TypeReference<List<Object>> LIST = new TypeReference<>() {};
  private final TenantDatabase db; private final ObjectMapper json; private final RunService runs;
  public RequirementService(TenantDatabase db, ObjectMapper json, RunService runs) { this.db = db; this.json = json; this.runs = runs; }
  public List<RequirementView> list(UUID org, UUID projectId, String status) { return db.inTenant(org, jdbc -> { StringBuilder sql = new StringBuilder("SELECT * FROM forgecore.fc_requirement WHERE organization_id = ? AND deleted_at IS NULL"); List<Object> args = new ArrayList<>(); args.add(org); if (projectId != null) { sql.append(" AND project_id = ?"); args.add(projectId); } if (status != null && !status.isBlank()) { sql.append(" AND status = ?"); args.add(status); } sql.append(" ORDER BY created_at DESC"); return jdbc.query(sql.toString(), (rs, row) -> view(rs), args.toArray()); }); }
  public List<RequirementView> listVisible(UUID org, UUID userId, boolean admin, UUID projectId, String status) { return db.inTenant(org, jdbc -> { StringBuilder sql = new StringBuilder("SELECT r.* FROM forgecore.fc_requirement r WHERE r.organization_id = ? AND r.deleted_at IS NULL"); List<Object> args = new ArrayList<>(); args.add(org); if (projectId != null) { sql.append(" AND r.project_id = ?"); args.add(projectId); } if (status != null && !status.isBlank()) { sql.append(" AND r.status = ?"); args.add(status); } if (!admin) { sql.append(" AND EXISTS (SELECT 1 FROM forgecore.fc_project_member m WHERE m.organization_id = r.organization_id AND m.project_id = r.project_id AND m.user_id = ?)"); args.add(userId); } sql.append(" ORDER BY r.created_at DESC"); return jdbc.query(sql.toString(), (rs, row) -> view(rs), args.toArray()); }); }
  public RequirementDetail get(UUID org, UUID requirementId) { return db.inTenant(org, jdbc -> { RequirementView req = find(jdbc, org, requirementId); List<RequirementVersionView> versions = jdbc.query("SELECT * FROM forgecore.fc_requirement_version WHERE organization_id = ? AND requirement_id = ? ORDER BY version_no DESC", (rs, row) -> versionView(rs), org, requirementId); return new RequirementDetail(req, versions.isEmpty() ? null : versions.getFirst(), versions); }); }
  public RequirementDetail create(UUID org, UUID user, CreateRequirement request) { if (request.projectId() == null || blank(request.requirementKey()) || blank(request.title()) || request.rawInput() == null) throw new IllegalArgumentException("projectId, requirementKey, title and rawInput are required"); if (!List.of("product","feature","bug","tech_debt","change").contains(request.requirementType())) throw new IllegalArgumentException("Unsupported requirementType"); String priority = blank(request.priority()) ? "medium" : request.priority(); if (!List.of("critical","high","medium","low").contains(priority)) throw new IllegalArgumentException("Unsupported priority"); UUID id = UUID.randomUUID(); UUID versionId = UUID.randomUUID(); return db.inTenant(org, jdbc -> { Integer projects = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, request.projectId()); if (projects == null || projects == 0) throw new IllegalArgumentException("Project not found"); jdbc.update("INSERT INTO forgecore.fc_requirement(id, organization_id, project_id, requirement_key, title, requirement_type, priority, status, current_version_no, owner_user_id, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 'draft', 1, ?, ?)", id, org, request.projectId(), request.requirementKey(), request.title(), request.requirementType(), priority, user, user); insertVersion(jdbc, versionId, org, id, 1, request.rawInput(), user, "user"); outbox(jdbc, org, id, "RequirementCreated", Map.of("requirementId", id.toString(), "projectId", request.projectId().toString())); audit(jdbc, org, request.projectId(), user, "requirement.created", id, null); return detail(jdbc, org, id); }); }
  public RequirementVersionView addVersion(UUID org, UUID user, UUID requirementId, RevisionRequest request) { if (request.rawInput() == null) throw new IllegalArgumentException("rawInput is required"); return db.inTenant(org, jdbc -> { RequirementView req = find(jdbc, org, requirementId); int next = req.currentVersionNo() + 1; UUID id = UUID.randomUUID(); insertVersion(jdbc, id, org, requirementId, next, request.rawInput(), user, "user"); jdbc.update("UPDATE forgecore.fc_requirement SET current_version_no = ?, status = 'draft', updated_at = now() WHERE organization_id = ? AND id = ?", next, org, requirementId); outbox(jdbc, org, requirementId, "RequirementRevised", Map.of("requirementId", requirementId.toString(), "versionNo", next, "changeReason", request.changeReason() == null ? "" : request.changeReason())); audit(jdbc, org, req.projectId(), user, "requirement.revised", requirementId, null); return versionViewById(jdbc, org, id); }); }
  public AnalysisAccepted analyze(UUID org, UUID user, UUID requirementId, AnalyzeRequest request) {
    if (request == null || request.workflowVersionId() == null) throw new IllegalArgumentException("workflowVersionId is required");
    return db.inTenant(org, jdbc -> {
      RequirementDetail detail = detail(jdbc, org, requirementId);
      if (detail.currentVersion() == null) throw new IllegalArgumentException("Requirement version not found");
      Map<String,Object> input = new LinkedHashMap<>();
      input.put("analysisProfile", blank(request.analysisProfile()) ? "standard_prd_analysis" : request.analysisProfile());
      input.put("constraints", request.constraints() == null ? Map.of() : request.constraints());
      input.put("rawInput", detail.currentVersion().rawInput());
      input.put("requirementId", requirementId.toString()); input.put("prompt", "Requirement: " + detail.requirement().title() + " (" + detail.requirement().requirementKey() + ")\n" + (detail.currentVersion().rawInput().get("description") == null ? "Raw input: " + write(detail.currentVersion().rawInput()) : String.valueOf(detail.currentVersion().rawInput().get("description"))));
      Map<String,Object> run = runs.create(org, user, new RunService.CreateRun(detail.requirement().projectId(), request.workflowVersionId(), requirementId, "需求分析: " + detail.requirement().title(), input, List.of()));
      UUID runId = (UUID) run.get("id");
      jdbc.update("UPDATE forgecore.fc_requirement SET status = 'analyzing', updated_at = now() WHERE organization_id = ? AND id = ?", org, requirementId);
      outbox(jdbc, org, requirementId, "RequirementAnalysisQueued", Map.of("requirementId", requirementId.toString(), "runId", runId.toString()));
      audit(jdbc, org, detail.requirement().projectId(), user, "requirement.analysis_queued", requirementId, runId);
      return new AnalysisAccepted(requirementId, runId, request.workflowVersionId(), "queued");
    });
  }
  public RequirementDiff compareVersions(UUID org, UUID requirementId, int fromVersion, int toVersion) {
    return db.inTenant(org, jdbc -> {
      RequirementVersionView from = versionByNumber(jdbc, org, requirementId, fromVersion); RequirementVersionView to = versionByNumber(jdbc, org, requirementId, toVersion);
      List<String> changed = new ArrayList<>();
      if (!Objects.equals(from.rawInput(), to.rawInput())) changed.add("rawInput");
      if (!Objects.equals(from.prdMarkdown(), to.prdMarkdown())) changed.add("prdMarkdown");
      if (!Objects.equals(from.prdJson(), to.prdJson())) changed.add("prdJson");
      if (!Objects.equals(from.userStories(), to.userStories())) changed.add("userStories");
      if (!Objects.equals(from.acceptanceCriteria(), to.acceptanceCriteria())) changed.add("acceptanceCriteria");
      if (!Objects.equals(from.openQuestions(), to.openQuestions())) changed.add("openQuestions");
      if (!Objects.equals(from.qualitySummary(), to.qualitySummary())) changed.add("qualitySummary");
      return new RequirementDiff(requirementId, fromVersion, toVersion, changed, from.checksum(), to.checksum());
    });
  }
  public RequirementView terminate(UUID org, UUID user, UUID requirementId, String reason) {
    return db.inTenant(org, jdbc -> {
      RequirementView current = find(jdbc, org, requirementId);
      if (Set.of("completed", "cancelled").contains(current.status())) throw new IllegalArgumentException("Requirement is already terminal");
      jdbc.update("UPDATE forgecore.fc_requirement SET status = 'cancelled', updated_at = now() WHERE organization_id = ? AND id = ?", org, requirementId);
      outbox(jdbc, org, requirementId, "RequirementTerminated", Map.of("requirementId", requirementId.toString(), "reason", reason == null ? "" : reason));
      audit(jdbc, org, current.projectId(), user, "requirement.terminated", requirementId, null);
      return find(jdbc, org, requirementId);
    });
  }
  public RequirementVersionView recordAnalysis(UUID org, UUID user, UUID requirementId, String prdMarkdown, Map<String,Object> prdJson, List<Object> userStories, List<Object> acceptanceCriteria, List<Object> openQuestions, Map<String,Object> qualitySummary, UUID runId) {
    return db.inTenant(org, jdbc -> {
      RequirementView current = find(jdbc, org, requirementId);
      if (runId != null) { Optional<RequirementVersionView> existing = jdbc.query("SELECT * FROM forgecore.fc_requirement_version WHERE organization_id = ? AND requirement_id = ? AND prd_json->>'analysisRunId' = ? ORDER BY version_no DESC LIMIT 1", (rs, row) -> versionView(rs), org, requirementId, runId.toString()).stream().findFirst(); if (existing.isPresent()) return existing.get(); }
      int versionNo = current.currentVersionNo() + 1; UUID versionId = UUID.randomUUID();
      Map<String,Object> raw = versionByNumber(jdbc, org, requirementId, current.currentVersionNo()).rawInput();
      Map<String,Object> analysisJson = new LinkedHashMap<>(prdJson == null ? Map.of() : prdJson); if (runId != null) analysisJson.put("analysisRunId", runId.toString());
      String markdown = prdMarkdown == null ? "" : prdMarkdown; String rawJson = write(analysisJson);
      jdbc.update("INSERT INTO forgecore.fc_requirement_version(id, organization_id, requirement_id, version_no, raw_input, prd_markdown, prd_json, user_stories, acceptance_criteria, open_questions, quality_summary, checksum, created_by_type, created_by) VALUES (?, ?, ?, ?, ?::jsonb, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb, ?, 'agent', ?) ON CONFLICT (requirement_id, version_no) DO NOTHING", versionId, org, requirementId, versionNo, write(raw), markdown, rawJson, write(userStories == null ? List.of() : userStories), write(acceptanceCriteria == null ? List.of() : acceptanceCriteria), write(openQuestions == null ? List.of() : openQuestions), write(qualitySummary == null ? Map.of() : qualitySummary), sha256(markdown + rawJson), user);
      jdbc.update("UPDATE forgecore.fc_requirement SET current_version_no = GREATEST(current_version_no, ?), status = 'waiting_approval', updated_at = now() WHERE organization_id = ? AND id = ?", versionNo, org, requirementId);
      outbox(jdbc, org, requirementId, "RequirementAnalysisCompleted", Map.of("requirementId", requirementId.toString(), "versionNo", versionNo, "runId", runId == null ? "" : runId.toString()));
      audit(jdbc, org, current.projectId(), user, "requirement.analysis_completed", requirementId, runId);
      return versionByNumber(jdbc, org, requirementId, versionNo);
    });
  }
  private RequirementVersionView versionByNumber(JdbcTemplate jdbc, UUID org, UUID requirementId, int versionNo) { return jdbc.query("SELECT * FROM forgecore.fc_requirement_version WHERE organization_id = ? AND requirement_id = ? AND version_no = ?", (rs, row) -> versionView(rs), org, requirementId, versionNo).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Requirement version not found: " + versionNo)); }
  private RequirementVersionView versionById(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.query("SELECT * FROM forgecore.fc_requirement_version WHERE organization_id = ? AND id = ?", (rs, row) -> versionView(rs), org, id).stream().findFirst().orElseThrow(); }
  private void insertVersion(JdbcTemplate jdbc, UUID id, UUID org, UUID requirementId, int versionNo, Map<String,Object> rawInput, UUID user, String createdByType) { String raw = write(rawInput); jdbc.update("INSERT INTO forgecore.fc_requirement_version(id, organization_id, requirement_id, version_no, raw_input, prd_json, user_stories, acceptance_criteria, open_questions, quality_summary, checksum, created_by_type, created_by) VALUES (?, ?, ?, ?, ?::jsonb, '{}'::jsonb, '[]'::jsonb, '[]'::jsonb, '[]'::jsonb, '{}'::jsonb, ?, ?, ?)", id, org, requirementId, versionNo, raw, "user".equals(createdByType) ? sha256(raw) : sha256(raw), createdByType, user); }
  private RequirementDetail detail(JdbcTemplate jdbc, UUID org, UUID id) { RequirementView req = find(jdbc, org, id); List<RequirementVersionView> versions = jdbc.query("SELECT * FROM forgecore.fc_requirement_version WHERE organization_id = ? AND requirement_id = ? ORDER BY version_no DESC", (rs, row) -> versionView(rs), org, id); return new RequirementDetail(req, versions.isEmpty() ? null : versions.getFirst(), versions); }
  private RequirementView find(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.query("SELECT * FROM forgecore.fc_requirement WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", (rs, row) -> view(rs), org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Requirement not found")); }
  private RequirementVersionView versionViewById(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.query("SELECT * FROM forgecore.fc_requirement_version WHERE organization_id = ? AND id = ?", (rs, row) -> versionView(rs), org, id).stream().findFirst().orElseThrow(); }
  private RequirementView view(ResultSet rs) throws SQLException { return new RequirementView(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getString("requirement_key"), rs.getString("title"), rs.getString("requirement_type"), rs.getString("priority"), rs.getString("status"), rs.getInt("current_version_no"), rs.getObject("owner_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant()); }
  private RequirementVersionView versionView(ResultSet rs) throws SQLException { return new RequirementVersionView(rs.getObject("id", UUID.class), rs.getInt("version_no"), readMap(rs.getString("raw_input")), rs.getString("prd_markdown"), readMap(rs.getString("prd_json")), readList(rs.getString("user_stories")), readList(rs.getString("acceptance_criteria")), readList(rs.getString("open_questions")), readMap(rs.getString("quality_summary")), rs.getString("checksum"), rs.getTimestamp("created_at").toInstant()); }
  private Map<String,Object> readMap(String value) { try { return value == null ? Map.of() : json.readValue(value, MAP); } catch (Exception ex) { throw new IllegalStateException(ex); } }
  private List<Object> readList(String value) { try { return value == null ? List.of() : json.readValue(value, LIST); } catch (Exception ex) { throw new IllegalStateException(ex); } }
  private String write(Object value) { try { return json.writeValueAsString(value == null ? Map.of() : value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  private static String sha256(String value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); } catch (Exception ex) { throw new IllegalStateException(ex); } }
  private void outbox(JdbcTemplate jdbc, UUID org, UUID aggregate, String type, Map<String,Object> payload) { jdbc.update("INSERT INTO forgecore.fc_outbox_event(id, organization_id, aggregate_type, aggregate_id, event_type, payload) VALUES (?, ?, 'requirement', ?, ?, ?::jsonb)", UUID.randomUUID(), org, aggregate, type, write(payload)); }
  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID user, String action, UUID id, UUID runId) { jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, run_id, metadata) VALUES (?, ?, 'user', ?, ?, 'requirement', ?, ?, '{}'::jsonb)", org, project, user, action, id, runId); }
  private static boolean blank(String value) { return value == null || value.isBlank(); }
  public record CreateRequirement(UUID projectId, String requirementKey, String title, String requirementType, String priority, Map<String,Object> rawInput) {}
  public record RevisionRequest(String changeReason, Map<String,Object> rawInput) {}
  public record AnalyzeRequest(String analysisProfile, UUID workflowVersionId, Map<String,Object> constraints) {}
  public record RequirementDiff(UUID requirementId, int fromVersion, int toVersion, List<String> changedFields, String fromChecksum, String toChecksum) {}
}

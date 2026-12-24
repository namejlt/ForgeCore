package com.forgecore.app.approval;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.common.ApiMaps;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.domain.DomainValidationException;
import com.forgecore.domain.approval.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
@Service
public class ApprovalService {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private static final TypeReference<List<Object>> LIST = new TypeReference<>() {};
  private final TenantDatabase db; private final ObjectMapper json;
  public ApprovalService(TenantDatabase db, ObjectMapper json) { this.db = db; this.json = json; }
  public UUID createPending(UUID org, UUID runId, String nodeKey, String approvalCode, String approvalType) { return createPending(org, runId, nodeKey, approvalCode, approvalType, 0); }
  public UUID createPending(UUID org, UUID runId, String nodeKey, String approvalCode, String approvalType, int iterationNo) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> run = jdbc.queryForMap("SELECT project_id, started_by FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ?", org, runId);
      jdbc.update("INSERT INTO forgecore.fc_node_execution(id, organization_id, run_id, node_key, node_type, iteration_no, status, started_at) VALUES (?, ?, ?, ?, 'human_gate', 0, 'pending', now()) ON CONFLICT (run_id, node_key, iteration_no) DO NOTHING", UUID.randomUUID(), org, runId, nodeKey);
      UUID executionId = jdbc.query("SELECT id FROM forgecore.fc_node_execution WHERE organization_id = ? AND run_id = ? AND node_key = ? AND iteration_no = 0", (rs, row) -> rs.getObject(1, UUID.class), org, runId, nodeKey).stream().findFirst().orElse(null);
      String type = Set.of("business","prd","prototype","ui","architecture","quality","release","exception").contains(approvalType) ? approvalType : "business";
      UUID id = null;
      boolean inserted = false;
      int actualIteration = Math.max(0, iterationNo);
      while (true) {
        UUID candidate = approvalId(org, runId, nodeKey, approvalCode, actualIteration++);
        List<String> existing = jdbc.query("SELECT status FROM forgecore.fc_approval WHERE organization_id = ? AND id = ?", (rs, row) -> rs.getString(1), org, candidate);
        id = candidate;
        if (existing.isEmpty()) {
          jdbc.update("INSERT INTO forgecore.fc_approval(id, organization_id, project_id, run_id, node_execution_id, approval_code, approval_type, status, requested_by, due_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'pending', ?, now() + interval '24 hours')", id, org, run.get("project_id"), runId, executionId, approvalCode, type, run.get("started_by"));
          inserted = true;
          break;
        }
        if (Set.of("pending","escalated","information_required").contains(existing.getFirst())) break;
      }
      if (executionId != null) jdbc.update("UPDATE forgecore.fc_node_execution SET status = 'waiting_approval', updated_at = now() WHERE id = ?", executionId);
      return id;
    });
  }
  public List<Map<String,Object>> pending(UUID org, UUID user, boolean admin) {
    return db.inTenant(org, jdbc -> {
      String select = """
          SELECT a.id, a.project_id, a.run_id, a.approval_code, a.approval_type, a.status,
                 a.approver_user_id, a.comment, a.due_at, a.created_at,
                 r.display_name AS run_name, r.status AS run_status, r.current_node_key,
                 r.requirement_id, p.name AS project_name, p.project_key,
                 req.title AS requirement_title, req.requirement_key
          FROM forgecore.fc_approval a
          JOIN forgecore.fc_workflow_run r ON r.organization_id = a.organization_id AND r.id = a.run_id
          JOIN forgecore.fc_project p ON p.organization_id = a.organization_id AND p.id = a.project_id
          LEFT JOIN forgecore.fc_requirement req ON req.organization_id = a.organization_id AND req.id = r.requirement_id
          WHERE a.organization_id = ?
            AND a.status IN ('pending','escalated','information_required')
            AND r.status NOT IN ('completed','cancelled','failed','terminated')
          """;
      if (admin) return ApiMaps.camel(jdbc.queryForList(select + " ORDER BY a.due_at NULLS LAST, a.created_at", org));
      return ApiMaps.camel(jdbc.queryForList(select + """
            AND (a.status = 'information_required' OR a.approver_user_id IS NULL OR a.approver_user_id = ?)
            AND EXISTS (SELECT 1 FROM forgecore.fc_project_member m WHERE m.organization_id = a.organization_id AND m.project_id = a.project_id AND m.user_id = ?)
            ORDER BY a.due_at NULLS LAST, a.created_at
          """, org, user, user));
    });
  }
  public Map<String,Object> decide(UUID org, UUID user, boolean admin, UUID approvalId, DecideRequest request) {
    if (request == null || request.decision() == null) throw new IllegalArgumentException("decision is required");
    return db.inTenant(org, jdbc -> {
      Map<String,Object> row = jdbc.queryForList("SELECT id, project_id, run_id, node_execution_id, approval_code, status, approver_user_id FROM forgecore.fc_approval WHERE organization_id = ? AND id = ? FOR UPDATE", org, approvalId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Approval not found"));
      UUID projectId = asUuid(row.get("project_id")); UUID runId = asUuid(row.get("run_id"));
      requireMember(jdbc, org, projectId, user, admin);
      UUID assigned = asUuid(row.get("approver_user_id")); if (assigned != null && !assigned.equals(user)) throw new AccessDeniedException("Approval is assigned to another user");
      GateType gate = gate(String.valueOf(row.get("approval_code"))); authorizeGate(jdbc, org, projectId, user, admin, gate); ApprovalStatus current = ApprovalStatus.valueOf(String.valueOf(row.get("status")).toUpperCase(Locale.ROOT));
      ApprovalDecision decision = ApprovalDecision.fromApi(request.decision());
      ApprovalCommand command = new ApprovalCommand(decision, request.comment(), request.artifactVersionId(), request.feedbackTargetNodeKey(), request.feedback(), request.informationRequest(), request.targetApproverUserId(), request.escalationReason());
      boolean canEdit = gate.ordinal() <= GateType.G04.ordinal();
      ApprovalTransition transition = ApprovalPolicy.decide(current, gate, command, canEdit);
      if (decision == ApprovalDecision.APPROVE_WITH_CHANGES) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_artifact WHERE organization_id = ? AND project_id = ? AND run_id = ? AND id = ?", Integer.class, org, projectId, runId, request.artifactVersionId());
        if (count == null || count == 0) throw new IllegalArgumentException("artifactVersionId does not belong to this run");
      }
      UUID nextApprover = user;
      if (decision == ApprovalDecision.ESCALATE && request.targetApproverUserId() != null) {
        requireMember(jdbc, org, projectId, request.targetApproverUserId(), true);
        nextApprover = request.targetApproverUserId();
      }
      String status = transition.status().name().toLowerCase(Locale.ROOT);
      Map<String,Object> payload = new LinkedHashMap<>();
      payload.put("decision", decision.apiValue()); payload.put("comment", request.comment());
      if (request.artifactVersionId() != null) payload.put("artifactVersionId", request.artifactVersionId().toString());
      if (request.feedbackTargetNodeKey() != null) payload.put("feedbackTargetNodeKey", request.feedbackTargetNodeKey());
      if (request.feedback() != null) payload.put("feedback", request.feedback());
      if (request.informationRequest() != null) payload.put("informationRequest", request.informationRequest());
      if (request.targetApproverUserId() != null) payload.put("targetApproverUserId", request.targetApproverUserId().toString());
      if (request.escalationReason() != null) payload.put("escalationReason", request.escalationReason());
      int updated = jdbc.update("UPDATE forgecore.fc_approval SET status = ?, decision = ?, comment = ?, approver_user_id = ?, decision_payload = ?::jsonb, decided_at = now() WHERE organization_id = ? AND id = ? AND status = ?", status, decision.apiValue(), request.comment(), nextApprover, write(payload), org, approvalId, current.name().toLowerCase(Locale.ROOT));
      if (updated == 0) throw new DomainValidationException("Approval changed concurrently; reload and retry");
      UUID executionId = asUuid(row.get("node_execution_id"));
      if (executionId != null) {
        String executionStatus = (decision == ApprovalDecision.APPROVE || decision == ApprovalDecision.APPROVE_WITH_CHANGES) ? "succeeded" : (decision == ApprovalDecision.PROVIDE_INFORMATION || decision == ApprovalDecision.ESCALATE) ? "waiting_approval" : "failed";
        jdbc.update("UPDATE forgecore.fc_node_execution SET status = ?, completed_at = CASE WHEN ? IN ('succeeded','failed') THEN now() ELSE completed_at END, updated_at = now() WHERE organization_id = ? AND id = ?", executionStatus, executionStatus, org, executionId);
      }
      jdbc.update("INSERT INTO forgecore.fc_outbox_event(id, organization_id, aggregate_type, aggregate_id, event_type, payload) VALUES (?, ?, 'approval', ?, 'ApprovalDecided', ?::jsonb)", UUID.randomUUID(), org, approvalId, write(Map.of("approvalId", approvalId.toString(), "status", status, "decision", decision.apiValue())));
      jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, run_id, metadata) VALUES (?, ?, 'user', ?, 'approval.decided', 'approval', ?, ?, ?::jsonb)", org, projectId, user, approvalId, runId, write(Map.of("status", status, "decision", decision.apiValue())));
      if (decision == ApprovalDecision.PROVIDE_INFORMATION) notifyRequester(jdbc, org, row, request.informationRequest());
      if (gate == GateType.G01) {
        List<UUID> requirementIds = jdbc.query("SELECT requirement_id FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ? AND requirement_id IS NOT NULL", (rs, r) -> rs.getObject(1, UUID.class), org, runId);
        if (!requirementIds.isEmpty()) { String requirementStatus = (decision == ApprovalDecision.APPROVE || decision == ApprovalDecision.APPROVE_WITH_CHANGES) ? "approved" : decision == ApprovalDecision.REQUEST_CHANGES ? "draft" : decision == ApprovalDecision.REJECT ? "rejected" : decision == ApprovalDecision.CANCEL ? "cancelled" : null; if (requirementStatus != null) jdbc.update("UPDATE forgecore.fc_requirement SET status = ?, updated_at = now() WHERE organization_id = ? AND id = ?", requirementStatus, org, requirementIds.getFirst()); }
      }
      return approvalView(jdbc, org, approvalId);
    });
  }
  public int escalateOverdue(UUID org) { return db.inTenant(org, jdbc -> { List<Map<String,Object>> overdue = jdbc.queryForList("SELECT id, project_id, run_id, requested_by FROM forgecore.fc_approval WHERE organization_id = ? AND status = 'pending' AND due_at IS NOT NULL AND due_at < now() FOR UPDATE SKIP LOCKED", org); for (Map<String,Object> row : overdue) { UUID id = (UUID) row.get("id"); jdbc.update("UPDATE forgecore.fc_approval SET status = 'escalated', decision_payload = jsonb_set(COALESCE(decision_payload, '{}'::jsonb), '{timeoutEscalated}', 'true'::jsonb, true) WHERE organization_id = ? AND id = ? AND status = 'pending'", org, id); jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, run_id, metadata) VALUES (?, ?, 'system', NULL, 'approval.timeout_escalated', 'approval', ?, ?, ?::jsonb)", org, row.get("project_id"), id, row.get("run_id"), write(Map.of("timeoutEscalated", true))); UUID requester = asUuid(row.get("requested_by")); if (requester != null) notify(jdbc, org, requester, "approval_timeout_escalated", "Approval timed out", "Approval " + id + " was escalated after timeout; it was not auto-approved", "approval", id.toString()); } return overdue.size(); }); }
  public Map<String,Object> detail(UUID org, UUID approvalId) {
    return db.inTenant(org, jdbc -> {
      Map<String,Object> approval = approvalView(jdbc, org, approvalId);
      UUID runId = asUuid(approval.get("runId"));
      UUID projectId = asUuid(approval.get("projectId"));

      Map<String,Object> run = new LinkedHashMap<>();
      UUID requirementId = null;
      UUID workflowVersionId = null;
      if (runId != null) {
        Map<String,Object> rawRun = jdbc.queryForList("SELECT id, display_name, status, current_node_key, project_id, requirement_id, workflow_version_id, created_at, started_at, completed_at, total_tokens, total_cost FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ?", org, runId).stream().findFirst().orElse(null);
        if (rawRun != null) {
          run = ApiMaps.camel(rawRun);
          requirementId = asUuid(rawRun.get("requirement_id"));
          workflowVersionId = asUuid(rawRun.get("workflow_version_id"));
        }
      }

      Map<String,Object> project = new LinkedHashMap<>();
      if (projectId != null) {
        project = jdbc.queryForList("SELECT id, project_key, name, description, status FROM forgecore.fc_project WHERE organization_id = ? AND id = ?", org, projectId).stream().findFirst().map(ApiMaps::camel).orElseGet(LinkedHashMap::new);
      }

      Map<String,Object> requirement = new LinkedHashMap<>();
      if (requirementId != null) {
        Map<String,Object> rawRequirement = jdbc.queryForList("""
            SELECT r.id, r.requirement_key, r.title, r.requirement_type, r.priority, r.status, r.current_version_no,
                   v.version_no, v.prd_markdown, v.raw_input::text AS raw_input,
                   v.acceptance_criteria::text AS acceptance_criteria, v.user_stories::text AS user_stories,
                   v.open_questions::text AS open_questions, v.quality_summary::text AS quality_summary
            FROM forgecore.fc_requirement r
            LEFT JOIN forgecore.fc_requirement_version v
              ON v.organization_id = r.organization_id AND v.requirement_id = r.id AND v.version_no = r.current_version_no
            WHERE r.organization_id = ? AND r.id = ?
            """, org, requirementId).stream().findFirst().orElse(null);
        if (rawRequirement != null) {
          requirement = ApiMaps.camel(rawRequirement);
          requirement.put("rawInput", readMap(rawRequirement.get("raw_input")));
          requirement.put("acceptanceCriteria", readList(rawRequirement.get("acceptance_criteria")));
          requirement.put("userStories", readList(rawRequirement.get("user_stories")));
          requirement.put("openQuestions", readList(rawRequirement.get("open_questions")));
          requirement.put("qualitySummary", readMap(rawRequirement.get("quality_summary")));
        }
      }

      Map<String,Object> workflow = new LinkedHashMap<>();
      if (workflowVersionId != null) {
        Map<String,Object> rawWorkflow = jdbc.queryForList("""
            SELECT w.id, w.workflow_code, w.name, w.category, v.id AS version_id, v.version_no,
                   v.status AS version_status, v.spec_json::text AS spec_json
            FROM forgecore.fc_workflow_version v
            JOIN forgecore.fc_workflow_definition w ON w.organization_id = v.organization_id AND w.id = v.workflow_id
            WHERE v.organization_id = ? AND v.id = ?
            """, org, workflowVersionId).stream().findFirst().orElse(null);
        if (rawWorkflow != null) {
          workflow = ApiMaps.camel(rawWorkflow);
          workflow.put("spec", readMap(rawWorkflow.get("spec_json")));
        }
      }

      List<Map<String,Object>> nodes = runId == null ? List.of() : ApiMaps.camel(jdbc.queryForList("""
          SELECT id, node_key, node_type, iteration_no, status, retry_count,
                 input_snapshot::text AS input_snapshot, output_snapshot::text AS output_snapshot,
                 error_code, error_message, started_at, completed_at
          FROM forgecore.fc_node_execution
          WHERE organization_id = ? AND run_id = ?
          ORDER BY created_at, id
          """, org, runId));

      List<Map<String,Object>> artifacts = new ArrayList<>();
      if (runId != null) {
        List<Map<String,Object>> rawArtifacts = jdbc.queryForList("""
            SELECT id, artifact_key, artifact_type, name, version_no, content_type, file_size_bytes,
                   checksum, metadata::text AS metadata, source_node_key, created_at
            FROM forgecore.fc_artifact
            WHERE organization_id = ? AND run_id = ?
            ORDER BY created_at DESC
            """, org, runId);
        for (Map<String,Object> raw : rawArtifacts) {
          Map<String,Object> artifact = ApiMaps.camel(raw);
          artifact.put("metadata", readMap(raw.get("metadata")));
          artifact.put("contentUrl", "/api/v1/artifacts/" + raw.get("id") + "/content");
          artifacts.add(artifact);
        }
      }

      List<Map<String,Object>> history = new ArrayList<>();
      List<Map<String,Object>> rawHistory = jdbc.queryForList("""
          SELECT id, action, actor_type, actor_id, run_id, metadata::text AS metadata, occurred_at
          FROM forgecore.fc_audit_event
          WHERE organization_id = ? AND resource_type = 'approval' AND resource_id = ?
          ORDER BY occurred_at DESC
          """, org, approvalId.toString());
      for (Map<String,Object> raw : rawHistory) {
        Map<String,Object> event = ApiMaps.camel(raw);
        event.put("metadata", readMap(raw.get("metadata")));
        history.add(event);
      }

      Map<String,Object> result = new LinkedHashMap<>();
      result.put("approval", approval);
      result.put("run", run);
      result.put("project", project);
      result.put("requirement", requirement);
      result.put("workflow", workflow);
      result.put("nodes", nodes);
      result.put("artifacts", artifacts);
      result.put("history", history);
      return result;
    });
  }
  public Map<String,Object> respondInformation(UUID org, UUID user, boolean admin, UUID approvalId, InformationRequest request) {
    if (request == null || request.response() == null || request.response().isBlank()) throw new IllegalArgumentException("response is required");
    return db.inTenant(org, jdbc -> {
      Map<String,Object> row = jdbc.queryForList("SELECT id, project_id, run_id, approver_user_id, status, decision_payload FROM forgecore.fc_approval WHERE organization_id = ? AND id = ? FOR UPDATE", org, approvalId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Approval not found"));
      requireMember(jdbc, org, asUuid(row.get("project_id")), user, admin);
      if (!"information_required".equals(String.valueOf(row.get("status")))) throw new IllegalArgumentException("Approval is not awaiting information");
      Map<String,Object> payload = readMap(row.get("decision_payload")); payload.put("informationResponse", request.response()); payload.put("informationProvidedBy", user.toString()); payload.put("informationProvidedAt", java.time.Instant.now().toString());
      int updated = jdbc.update("UPDATE forgecore.fc_approval SET status = 'pending', decision = NULL, approver_user_id = NULL, decision_payload = ?::jsonb, decided_at = NULL WHERE organization_id = ? AND id = ? AND status = 'information_required'", write(payload), org, approvalId);
      if (updated == 0) throw new DomainValidationException("Approval changed concurrently; reload and retry");
      UUID requester = asUuid(row.get("approver_user_id")); if (requester != null) notify(jdbc, org, requester, "approval_information_provided", "Approval information provided", "Additional information is available for approval " + approvalId, "approval", approvalId.toString());
      jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, run_id, metadata) VALUES (?, ?, 'user', ?, 'approval.information_provided', 'approval', ?, ?, '{}'::jsonb)", org, row.get("project_id"), user, approvalId, row.get("run_id"));
      return approvalView(jdbc, org, approvalId);
    });
  }
  private void authorizeGate(JdbcTemplate jdbc, UUID org, UUID projectId, UUID user, boolean admin, GateType gate) { if (admin) return; String role = jdbc.query("SELECT member_role FROM forgecore.fc_project_member WHERE organization_id = ? AND project_id = ? AND user_id = ?", (rs, row) -> rs.getString(1), org, projectId, user).stream().findFirst().orElse("viewer"); Set<String> allowed = switch (gate) { case G01 -> Set.of("owner","manager","product","developer","tester","operator","viewer"); case G02 -> Set.of("owner","manager","product"); case G03 -> Set.of("owner","manager","product"); case G04 -> Set.of("owner","manager","product","developer"); case G05, G06 -> Set.of("owner","manager","developer","tester"); case G07 -> Set.of("owner","manager","product","tester"); case G08 -> Set.of("owner","manager","operator"); }; if (!allowed.contains(role)) throw new AccessDeniedException("Project role " + role + " cannot decide gate " + gate); }
  private void notifyRequester(JdbcTemplate jdbc, UUID org, Map<String,Object> approval, String request) { Object requester = jdbc.queryForObject("SELECT started_by FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ?", UUID.class, org, approval.get("run_id")); if (requester != null) notify(jdbc, org, (UUID) requester, "approval_information_requested", "Approval information requested", request == null ? "Additional approval information is required" : request, "approval", String.valueOf(approval.get("id"))); }
  private void notify(JdbcTemplate jdbc, UUID org, UUID user, String type, String title, String body, String resourceType, String resourceId) { jdbc.update("INSERT INTO forgecore.fc_notification(id, organization_id, user_id, notification_type, title, body, resource_type, resource_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID(), org, user, type, title, body, resourceType, resourceId); }
  private void requireMember(JdbcTemplate jdbc, UUID org, UUID projectId, UUID user, boolean admin) { if (admin) return; Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project_member WHERE organization_id = ? AND project_id = ? AND user_id = ?", Integer.class, org, projectId, user); if (count == null || count == 0) throw new AccessDeniedException("User is not a project member"); }
  private Map<String,Object> approvalView(JdbcTemplate jdbc, UUID org, UUID id) {
    Map<String,Object> raw = jdbc.queryForList("SELECT id, project_id, run_id, node_execution_id, approval_code, approval_type, status, decision, comment, approver_user_id, decision_payload::text AS decision_payload, decided_at, due_at, created_at FROM forgecore.fc_approval WHERE organization_id = ? AND id = ?", org, id).getFirst();
    Map<String,Object> view = ApiMaps.camel(raw);
    view.put("decisionPayload", readMap(raw.get("decision_payload")));
    return view;
  }
  private static UUID approvalId(UUID org, UUID runId, String nodeKey, String approvalCode, int iterationNo) {
    return UUID.nameUUIDFromBytes(("approval:" + org + ":" + runId + ":" + nodeKey + ":" + approvalCode + ":" + iterationNo).getBytes(StandardCharsets.UTF_8));
  }
  private Map<String,Object> readMap(Object value) { if (value == null || String.valueOf(value).isBlank()) return new LinkedHashMap<>(); try { return new LinkedHashMap<>(json.readValue(String.valueOf(value), MAP)); } catch (Exception ex) { throw new IllegalStateException("Invalid approval payload", ex); } }
  private List<Object> readList(Object value) { if (value == null || String.valueOf(value).isBlank()) return List.of(); try { return new ArrayList<>(json.readValue(String.valueOf(value), LIST)); } catch (Exception ex) { return List.of(); } }
  private static GateType gate(String code) { try { return GateType.valueOf(code.substring(0, Math.min(3, code.length())).toUpperCase(Locale.ROOT)); } catch (Exception ex) { return GateType.G01; } }
  private static UUID asUuid(Object value) { return value instanceof UUID id ? id : null; }
  private String write(Object value) { try { return json.writeValueAsString(value == null ? Map.of() : value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  public record DecideRequest(String decision, String comment, UUID artifactVersionId, String feedbackTargetNodeKey, String feedback, String informationRequest, UUID targetApproverUserId, String escalationReason) {}
  public record InformationRequest(String response) {}
}

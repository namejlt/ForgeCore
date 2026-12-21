package com.forgecore.app.approval;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.domain.approval.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
@Service
public class ApprovalService {
  private final TenantDatabase db; private final ObjectMapper json;
  public ApprovalService(TenantDatabase db, ObjectMapper json) { this.db = db; this.json = json; }
  public List<Map<String,Object>> pending(UUID org, UUID user) { return db.inTenant(org, jdbc -> jdbc.queryForList("SELECT id, project_id, run_id, approval_code, approval_type, status, approver_user_id, comment, due_at, created_at FROM forgecore.fc_approval WHERE organization_id = ? AND status IN ('pending','escalated') AND (approver_user_id IS NULL OR approver_user_id = ?) ORDER BY due_at NULLS LAST, created_at", org, user)); }
  public Map<String,Object> decide(UUID org, UUID user, UUID approvalId, DecideRequest request) { return db.inTenant(org, jdbc -> {
    Map<String,Object> row = jdbc.queryForList("SELECT id, project_id, run_id, approval_code, status, approver_user_id FROM forgecore.fc_approval WHERE organization_id = ? AND id = ?", org, approvalId).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Approval not found"));
    UUID assigned = (UUID) row.get("approver_user_id"); if (assigned != null && !assigned.equals(user)) throw new AccessDeniedException("Approval is assigned to another user");
    GateType gate = gate(String.valueOf(row.get("approval_code"))); ApprovalStatus current = ApprovalStatus.valueOf(String.valueOf(row.get("status")).toUpperCase(Locale.ROOT));
    ApprovalDecision decision = ApprovalDecision.fromApi(request.decision()); ApprovalCommand command = new ApprovalCommand(decision, request.comment(), request.artifactVersionId(), request.feedbackTargetNodeKey(), request.feedback(), request.informationRequest(), request.targetApproverUserId(), request.escalationReason());
    boolean canEdit = gate.ordinal() <= GateType.G04.ordinal();
    ApprovalTransition transition = ApprovalPolicy.decide(current, gate, command, canEdit);
    if (decision == ApprovalDecision.APPROVE_WITH_CHANGES) { Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_artifact WHERE organization_id = ? AND run_id = ? AND id = ?", Integer.class, org, row.get("run_id"), request.artifactVersionId()); if (count == null || count == 0) throw new IllegalArgumentException("artifactVersionId does not belong to this run"); }
    String status = transition.status().name().toLowerCase(Locale.ROOT); Map<String,Object> payload = new LinkedHashMap<>(); payload.put("decision", decision.apiValue()); payload.put("comment", request.comment()); if (request.artifactVersionId() != null) payload.put("artifactVersionId", request.artifactVersionId()); if (request.feedbackTargetNodeKey() != null) payload.put("feedbackTargetNodeKey", request.feedbackTargetNodeKey()); if (request.feedback() != null) payload.put("feedback", request.feedback()); if (request.informationRequest() != null) payload.put("informationRequest", request.informationRequest()); if (request.targetApproverUserId() != null) payload.put("targetApproverUserId", request.targetApproverUserId()); if (request.escalationReason() != null) payload.put("escalationReason", request.escalationReason());
    jdbc.update("UPDATE forgecore.fc_approval SET status = ?, decision = ?, comment = ?, approver_user_id = ?, decision_payload = ?::jsonb, decided_at = now() WHERE organization_id = ? AND id = ?", status, decision.apiValue(), request.comment(), user, write(payload), org, approvalId);
    jdbc.update("INSERT INTO forgecore.fc_outbox_event(id, organization_id, aggregate_type, aggregate_id, event_type, payload) VALUES (?, ?, 'approval', ?, 'ApprovalDecided', ?::jsonb)", UUID.randomUUID(), org, approvalId, write(Map.of("approvalId", approvalId.toString(), "status", status, "decision", decision.apiValue())));
    jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, run_id, metadata) VALUES (?, ?, 'user', ?, 'approval.decided', 'approval', ?, ?, ?::jsonb)", org, row.get("project_id"), user, approvalId, row.get("run_id"), write(Map.of("status", status, "decision", decision.apiValue())));
    return jdbc.queryForList("SELECT id, project_id, run_id, approval_code, status, decision, comment, approver_user_id, decision_payload, decided_at FROM forgecore.fc_approval WHERE organization_id = ? AND id = ?", org, approvalId).getFirst();
  }); }
  private static GateType gate(String code) { try { return GateType.valueOf(code.substring(0, Math.min(3, code.length())).toUpperCase(Locale.ROOT)); } catch (Exception ex) { return GateType.G01; } }
  private String write(Object value) { try { return json.writeValueAsString(value == null ? Map.of() : value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  public record DecideRequest(String decision, String comment, UUID artifactVersionId, String feedbackTargetNodeKey, String feedback, String informationRequest, UUID targetApproverUserId, String escalationReason) {}
}

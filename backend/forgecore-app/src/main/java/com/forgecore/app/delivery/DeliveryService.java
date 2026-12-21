package com.forgecore.app.delivery;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.gitlab.*;
import com.forgecore.app.common.ApiMaps;
import com.forgecore.app.persistence.TenantDatabase;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class DeliveryService {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private final TenantDatabase db; private final ObjectMapper json; private final GitLabPort gitlab; private final ReleaseTargetAdapter releases;
  public DeliveryService(TenantDatabase db, ObjectMapper json, GitLabPort gitlab, ReleaseTargetAdapter releases) { this.db = db; this.json = json; this.gitlab = gitlab; this.releases = releases; }
  public List<EnvironmentView> environments(UUID org, UUID projectId) { return db.inTenant(org, jdbc -> jdbc.query("SELECT * FROM forgecore.fc_deployment_environment WHERE organization_id = ? AND project_id = ? ORDER BY environment_code", (rs, row) -> environment(rs), org, projectId)); }
  public EnvironmentView createEnvironment(UUID org, UUID user, EnvironmentRequest request) {
    if (request == null || request.projectId() == null || blank(request.environmentCode()) || blank(request.name()) || !Set.of("development","test","staging","production").contains(request.environmentType())) throw new IllegalArgumentException("Invalid deployment environment");
    if (!blank(request.secretRef()) && !request.secretRef().matches("^(env|file|vault|k8s):.+")) throw new IllegalArgumentException("secretRef must use env:, file:, vault: or k8s: scheme");
    return db.inTenant(org, jdbc -> {
      requireProject(jdbc, org, request.projectId());
      UUID id = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_deployment_environment(id, organization_id, project_id, environment_code, name, environment_type, deployment_target, secret_ref, policy, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, 'active')", id, org, request.projectId(), request.environmentCode(), request.name(), request.environmentType(), request.deploymentTarget(), request.secretRef(), write(request.policy()));
      audit(jdbc, org, request.projectId(), user, "environment.created", "deployment_environment", id, null, Map.of("environmentType", request.environmentType()));
      return findEnvironment(jdbc, org, id);
    });
  }
  public List<DeliveryView> list(UUID org, UUID projectId) { return db.inTenant(org, jdbc -> jdbc.query("SELECT * FROM forgecore.fc_delivery WHERE organization_id = ? AND (?::uuid IS NULL OR project_id = ?) ORDER BY created_at DESC", (rs, row) -> delivery(rs), org, projectId, projectId)); }
  public DeliveryView get(UUID org, UUID deliveryId) { return db.inTenant(org, jdbc -> findDelivery(jdbc, org, deliveryId)); }
  public DeliveryView createDelivery(UUID org, UUID user, CreateDelivery request) {
    if (request == null || request.runId() == null || request.repositoryId() == null || blank(request.sourceBranch()) || blank(request.targetBranch())) throw new IllegalArgumentException("runId, repositoryId, sourceBranch and targetBranch are required");
    Claim claim = db.inTenant(org, jdbc -> {
      Map<String,Object> run = jdbc.queryForList("SELECT project_id FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ?", org, request.runId()).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Run not found"));
      UUID projectId = asUuid(run.get("project_id"));
      Map<String,Object> repo = jdbc.queryForList("SELECT r.gitlab_instance_url, r.gitlab_project_id, r.credential_secret_ref, pr.project_id FROM forgecore.fc_repository r JOIN forgecore.fc_project_repository pr ON pr.repository_id = r.id AND pr.organization_id = r.organization_id WHERE r.organization_id = ? AND r.id = ? AND r.status = 'active'", org, request.repositoryId()).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Repository not found"));
      if (!projectId.equals(asUuid(repo.get("project_id")))) throw new IllegalArgumentException("Repository does not belong to run project");
      List<DeliveryView> existing = jdbc.query("SELECT * FROM forgecore.fc_delivery WHERE organization_id = ? AND run_id = ? AND repository_id = ?", (rs, row) -> delivery(rs), org, request.runId(), request.repositoryId());
      if (!existing.isEmpty()) {
        DeliveryView current = existing.getFirst();
        if ("failed".equals(current.status()) && current.mergeRequestIid() == null) {
          int reclaimed = jdbc.update("UPDATE forgecore.fc_delivery SET status = 'created', summary = ?::jsonb, updated_at = now() WHERE organization_id = ? AND id = ? AND status = 'failed' AND merge_request_iid IS NULL", write(Map.of("retrying", true, "title", blank(request.title()) ? "" : request.title())), org, current.id());
          if (reclaimed == 1) return new Claim(current.id(), new CreateContext(projectId, String.valueOf(repo.get("gitlab_instance_url")), ((Number) repo.get("gitlab_project_id")).longValue(), String.valueOf(repo.get("credential_secret_ref"))), true);
        }
        return new Claim(current.id(), null, false);
      }
      UUID id = UUID.randomUUID();
      int inserted = jdbc.update("INSERT INTO forgecore.fc_delivery(id, organization_id, project_id, run_id, repository_id, source_branch, target_branch, status, summary) VALUES (?, ?, ?, ?, ?, ?, ?, 'created', ?::jsonb) ON CONFLICT (run_id, repository_id) DO NOTHING", id, org, projectId, request.runId(), request.repositoryId(), request.sourceBranch(), request.targetBranch(), write(Map.of("externalStatus", "pending", "title", blank(request.title()) ? "" : request.title())));
      if (inserted == 0) {
        DeliveryView current = jdbc.query("SELECT * FROM forgecore.fc_delivery WHERE organization_id = ? AND run_id = ? AND repository_id = ?", (rs, row) -> delivery(rs), org, request.runId(), request.repositoryId()).getFirst();
        return new Claim(current.id(), null, false);
      }
      return new Claim(id, new CreateContext(projectId, String.valueOf(repo.get("gitlab_instance_url")), ((Number) repo.get("gitlab_project_id")).longValue(), String.valueOf(repo.get("credential_secret_ref"))), true);
    });
    if (!claim.claimed()) return db.inTenant(org, jdbc -> findDelivery(jdbc, org, claim.deliveryId()));
    GitLabMergeRequest mr = null;
    try {
      if (request.createMergeRequest() == null || request.createMergeRequest()) mr = gitlab.createMergeRequest(claim.context().instanceUrl(), claim.context().gitlabProjectId(), claim.context().secretRef(), request.sourceBranch(), request.targetBranch(), blank(request.title()) ? "ForgeCore delivery " + request.runId() : request.title(), request.description());
    } catch (RuntimeException ex) {
      db.inTenant(org, jdbc -> { jdbc.update("UPDATE forgecore.fc_delivery SET status = 'failed', summary = ?::jsonb, updated_at = now() WHERE organization_id = ? AND id = ?", write(Map.of("error", ex.getMessage() == null ? "GitLab merge request failed" : ex.getMessage())), org, claim.deliveryId()); return null; });
      throw ex;
    }
    GitLabMergeRequest finalMr = mr;
    return db.inTenant(org, jdbc -> {
      String status = finalMr == null ? "created" : "pr_open";
      Map<String,Object> summary = new LinkedHashMap<>(); summary.put("title", blank(request.title()) ? "" : request.title()); if (finalMr != null) { summary.put("mergeRequestIid", finalMr.iid()); summary.put("mergeRequestUrl", finalMr.webUrl()); summary.put("state", finalMr.state()); }
      jdbc.update("UPDATE forgecore.fc_delivery SET commit_sha = ?, merge_request_iid = ?, merge_request_url = ?, status = ?, summary = ?::jsonb, updated_at = now() WHERE organization_id = ? AND id = ?", finalMr == null ? null : finalMr.sha(), finalMr == null ? null : finalMr.iid(), finalMr == null ? null : finalMr.webUrl(), status, write(summary), org, claim.deliveryId());
      outbox(jdbc, org, claim.deliveryId(), "DeliveryCreated", Map.of("deliveryId", claim.deliveryId().toString(), "runId", request.runId().toString(), "mergeRequestIid", finalMr == null ? 0 : finalMr.iid()));
      audit(jdbc, org, claim.context().projectId(), user, "delivery.created", "delivery", claim.deliveryId(), request.runId(), Map.of("mergeRequestIid", finalMr == null ? 0 : finalMr.iid()));
      return findDelivery(jdbc, org, claim.deliveryId());
    });
  }
  public DeliveryView triggerPipeline(UUID org, UUID user, UUID deliveryId, TriggerPipelineRequest request) { if (request == null || blank(request.ref())) throw new IllegalArgumentException("ref is required"); PipelineContext context = db.inTenant(org, jdbc -> { DeliveryView delivery = findDelivery(jdbc, org, deliveryId); Map<String,Object> repo = jdbc.queryForList("SELECT gitlab_instance_url, gitlab_project_id, credential_secret_ref FROM forgecore.fc_repository WHERE organization_id = ? AND id = ?", org, delivery.repositoryId()).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Repository not found")); return new PipelineContext(delivery, String.valueOf(repo.get("gitlab_instance_url")), ((Number) repo.get("gitlab_project_id")).longValue(), String.valueOf(repo.get("credential_secret_ref"))); }); GitLabPipeline pipeline = gitlab.triggerPipeline(context.instanceUrl(), context.gitlabProjectId(), context.secretRef(), request.ref(), request.variables() == null ? Map.of() : request.variables()); return db.inTenant(org, jdbc -> { jdbc.update("UPDATE forgecore.fc_delivery SET pipeline_id = ?, pipeline_url = ?, status = CASE WHEN status IN ('created','pr_open') THEN 'pipeline_running' ELSE status END, updated_at = now() WHERE organization_id = ? AND id = ?", pipeline.id(), pipeline.webUrl(), org, deliveryId); outbox(jdbc, org, deliveryId, "DeliveryPipelineTriggered", Map.of("deliveryId", deliveryId.toString(), "pipelineId", pipeline.id(), "ref", request.ref())); audit(jdbc, org, context.delivery().projectId(), user, "delivery.pipeline_triggered", "delivery", deliveryId, context.delivery().runId(), Map.of("pipelineId", pipeline.id())); return findDelivery(jdbc, org, deliveryId); }); }
  public DeploymentView deploy(UUID org, UUID user, UUID deliveryId, DeployRequest request) {
    if (request == null || request.environmentId() == null) throw new IllegalArgumentException("environmentId is required");
    DeployContext ctx = db.inTenant(org, jdbc -> {
      DeliveryView d = findDelivery(jdbc, org, deliveryId);
      if (!Set.of("ready_for_acceptance","accepted","release_pending").contains(d.status())) throw new IllegalArgumentException("Delivery is not deployable in status " + d.status());
      EnvironmentView env = findEnvironment(jdbc, org, request.environmentId());
      if (!env.projectId().equals(d.projectId())) throw new IllegalArgumentException("Environment belongs to another project");
      if ("production".equals(env.environmentType()) && !d.releaseApproved()) throw new IllegalArgumentException("Production deployment requires G08 release approval");
      UUID deploymentId = UUID.randomUUID(); String version = blank(request.versionTag()) ? d.versionTag() : request.versionTag();
      jdbc.update("INSERT INTO forgecore.fc_deployment_record(id, organization_id, project_id, delivery_id, environment_id, status, release_version, created_by) VALUES (?, ?, ?, ?, ?, 'requested', ?, ?)", deploymentId, org, d.projectId(), deliveryId, env.id(), version, user);
      return new DeployContext(deploymentId, d, env);
    });
    ReleaseReceipt receipt;
    try {
      receipt = releases.request(new ReleaseRequest(ctx.deploymentId(), deliveryId, ctx.delivery().projectId(), ctx.environment().id(), ctx.environment().environmentType(), ctx.environment().deploymentTarget(), ctx.environment().secretRef(), blank(request.versionTag()) ? ctx.delivery().versionTag() : request.versionTag(), null, user.toString()));
    } catch (RuntimeException ex) {
      db.inTenant(org, jdbc -> { jdbc.update("UPDATE forgecore.fc_deployment_record SET status = 'failed', details = ?::jsonb, completed_at = now() WHERE organization_id = ? AND id = ?", write(Map.of("message", ex.getMessage() == null ? "" : ex.getMessage())), org, ctx.deploymentId()); return null; });
      throw ex;
    }
    return db.inTenant(org, jdbc -> {
      String status = normalizeDeploymentStatus(receipt.status());
      jdbc.update("UPDATE forgecore.fc_deployment_record SET status = ?, external_id = ?, details = ?::jsonb, completed_at = CASE WHEN ? IN ('succeeded','failed','rolled_back','cancelled') THEN now() ELSE completed_at END WHERE organization_id = ? AND id = ?", status, receipt.externalId(), write(Map.of("message", receipt.message() == null ? "" : receipt.message(), "externalUrl", receipt.externalUrl() == null ? "" : receipt.externalUrl())), status, org, ctx.deploymentId());
      String deliveryStatus = "succeeded".equals(status) ? "deployed" : "failed".equals(status) ? "failed" : ctx.delivery().status();
      jdbc.update("UPDATE forgecore.fc_delivery SET environment_id = ?, version_tag = COALESCE(?, version_tag), deployment_reference = ?, status = ?, updated_at = now() WHERE organization_id = ? AND id = ?", ctx.environment().id(), blank(request.versionTag()) ? ctx.delivery().versionTag() : request.versionTag(), receipt.externalId(), deliveryStatus, org, deliveryId);
      outbox(jdbc, org, deliveryId, "DeploymentRequested", Map.of("deploymentId", ctx.deploymentId().toString(), "environmentId", ctx.environment().id().toString(), "status", status));
      audit(jdbc, org, ctx.delivery().projectId(), user, "delivery.deploy_requested", "deployment", ctx.deploymentId(), ctx.delivery().runId(), Map.of("status", status));
      return findDeployment(jdbc, org, ctx.deploymentId());
    });
  }
  public DeliveryView approveRelease(UUID org, UUID user, UUID deliveryId, ReleaseApprovalRequest request) {
    if (request == null) throw new IllegalArgumentException("approval request is required");
    return db.inTenant(org, jdbc -> {
      DeliveryView d = findDelivery(jdbc, org, deliveryId);
      if (request.approved() && !"accepted".equals(d.status())) throw new IllegalArgumentException("G07 user acceptance is required before G08 release approval");
      if (request.approved()) {
        jdbc.update("UPDATE forgecore.fc_delivery SET release_approved_by = ?, release_approved_at = now(), status = CASE WHEN status IN ('accepted','ready_for_acceptance') THEN 'release_pending' ELSE status END, updated_at = now() WHERE organization_id = ? AND id = ?", user, org, deliveryId);
        outbox(jdbc, org, deliveryId, "ReleaseApproved", Map.of("deliveryId", deliveryId.toString(), "comment", request.comment() == null ? "" : request.comment()));
      }
      audit(jdbc, org, d.projectId(), user, "delivery.release_approval", "delivery", deliveryId, d.runId(), Map.of("approved", request.approved()));
      return findDelivery(jdbc, org, deliveryId);
    });
  }
  public Map<String,Object> report(UUID org, UUID deliveryId) { return db.inTenant(org, jdbc -> { DeliveryView delivery = findDelivery(jdbc, org, deliveryId); List<DeploymentView> history = deployments(jdbc, org, deliveryId); List<Map<String,Object>> approvals = jdbc.queryForList("SELECT id, approval_code, approval_type, status, decision, approver_user_id, decided_at FROM forgecore.fc_approval WHERE organization_id = ? AND (delivery_id = ? OR run_id = ?) ORDER BY created_at", org, deliveryId, delivery.runId()); Map<String,Object> report = new LinkedHashMap<>(); report.put("delivery", delivery); report.put("deployments", history); report.put("approvals", ApiMaps.camel(approvals)); report.put("readyForAcceptance", Set.of("ready_for_acceptance","accepted","release_pending","deployed","rolled_back").contains(delivery.status())); report.put("productionReleaseApproved", delivery.releaseApproved()); report.put("generatedAt", java.time.Instant.now()); return report; }); }
  public DeliveryView accept(UUID org, UUID user, UUID deliveryId) { return db.inTenant(org, jdbc -> { DeliveryView d = findDelivery(jdbc, org, deliveryId); if (!Set.of("ready_for_acceptance","deployed").contains(d.status())) throw new IllegalArgumentException("Delivery is not ready for G07 acceptance"); int updated = jdbc.update("UPDATE forgecore.fc_delivery SET status = 'accepted', updated_at = now() WHERE organization_id = ? AND id = ? AND status IN ('ready_for_acceptance','deployed')", org, deliveryId); if (updated == 0) throw new IllegalStateException("Delivery changed concurrently"); outbox(jdbc, org, deliveryId, "DeliveryAccepted", Map.of("deliveryId", deliveryId.toString())); audit(jdbc, org, d.projectId(), user, "delivery.accepted", "delivery", deliveryId, d.runId(), Map.of()); return findDelivery(jdbc, org, deliveryId); }); }
  public DeploymentView rollback(UUID org, UUID user, UUID deliveryId) {
    RollbackContext ctx = db.inTenant(org, jdbc -> { DeliveryView d = findDelivery(jdbc, org, deliveryId); if (!"deployed".equals(d.status())) throw new IllegalArgumentException("Only deployed deliveries can be rolled back"); DeploymentView last = deployments(jdbc, org, deliveryId).stream().filter(x -> "succeeded".equals(x.status())).findFirst().orElseThrow(() -> new IllegalArgumentException("No successful deployment to roll back from")); UUID id = UUID.randomUUID(); jdbc.update("INSERT INTO forgecore.fc_deployment_record(id, organization_id, project_id, delivery_id, environment_id, status, rollback_of, created_by) VALUES (?, ?, ?, ?, ?, 'requested', ?, ?)", id, org, d.projectId(), deliveryId, last.environmentId(), last.id(), user); return new RollbackContext(id, d, last, findEnvironment(jdbc, org, last.environmentId())); });
    try {
      ReleaseReceipt receipt = releases.rollback(new ReleaseRequest(ctx.deploymentId(), deliveryId, ctx.delivery().projectId(), ctx.last().environmentId(), ctx.environment().environmentType(), ctx.environment().deploymentTarget(), ctx.environment().secretRef(), ctx.delivery().versionTag(), ctx.last().id(), user.toString()));
      return db.inTenant(org, jdbc -> { jdbc.update("UPDATE forgecore.fc_deployment_record SET status = 'rolled_back', external_id = ?, completed_at = now(), details = ?::jsonb WHERE organization_id = ? AND id = ?", receipt.externalId(), write(Map.of("message", receipt.message() == null ? "" : receipt.message())), org, ctx.deploymentId()); jdbc.update("UPDATE forgecore.fc_delivery SET status = 'rolled_back', updated_at = now() WHERE organization_id = ? AND id = ?", org, deliveryId); outbox(jdbc, org, deliveryId, "DeliveryRolledBack", Map.of("deliveryId", deliveryId.toString(), "deploymentId", ctx.deploymentId().toString())); audit(jdbc, org, ctx.delivery().projectId(), user, "delivery.rolled_back", "delivery", deliveryId, ctx.delivery().runId(), Map.of()); return findDeployment(jdbc, org, ctx.deploymentId()); });
    } catch (RuntimeException ex) {
      db.inTenant(org, jdbc -> { jdbc.update("UPDATE forgecore.fc_deployment_record SET status = 'failed', details = ?::jsonb, completed_at = now() WHERE organization_id = ? AND id = ?", write(Map.of("message", ex.getMessage() == null ? "" : ex.getMessage())), org, ctx.deploymentId()); return null; });
      throw ex;
    }
  }
  public DeploymentView completeDeployment(UUID org, UUID user, UUID deploymentId, CompleteDeployment request) {
    if (request == null || !Set.of("running","succeeded","failed","cancelled").contains(request.status())) throw new IllegalArgumentException("Invalid deployment status");
    return db.inTenant(org, jdbc -> {
      DeploymentView d = findDeployment(jdbc, org, deploymentId);
      if (!Set.of("requested","running").contains(d.status())) throw new IllegalArgumentException("Deployment is already terminal: " + d.status());
      jdbc.update("UPDATE forgecore.fc_deployment_record SET status = ?, external_id = COALESCE(?, external_id), completed_at = CASE WHEN ? IN ('succeeded','failed','cancelled') THEN now() ELSE completed_at END, details = details || ?::jsonb WHERE organization_id = ? AND id = ?", request.status(), request.externalId(), request.status(), write(Map.of("message", request.message() == null ? "" : request.message())), org, deploymentId);
      String deliveryStatus = "succeeded".equals(request.status()) ? "deployed" : "failed".equals(request.status()) ? "failed" : null;
      if (deliveryStatus != null) jdbc.update("UPDATE forgecore.fc_delivery SET status = ?, updated_at = now() WHERE organization_id = ? AND id = ?", deliveryStatus, org, d.deliveryId());
      audit(jdbc, org, d.projectId(), user, "deployment.completed", "deployment", deploymentId, null, Map.of("status", request.status()));
      return findDeployment(jdbc, org, deploymentId);
    });
  }
  public List<DeploymentView> deployments(UUID org, UUID deliveryId) { return db.inTenant(org, jdbc -> deployments(jdbc, org, deliveryId)); }
  private List<DeploymentView> deployments(JdbcTemplate jdbc, UUID org, UUID deliveryId) { return jdbc.query("SELECT * FROM forgecore.fc_deployment_record WHERE organization_id = ? AND delivery_id = ? ORDER BY created_at DESC", (rs, row) -> deployment(rs), org, deliveryId); }
  private String normalizeDeploymentStatus(String status) { if (status == null) return "requested"; return Set.of("requested","running","succeeded","failed","rolled_back","cancelled").contains(status) ? status : "requested"; }
  private void requireProject(JdbcTemplate jdbc, UUID org, UUID projectId) { Integer count = jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project WHERE organization_id = ? AND id = ? AND deleted_at IS NULL", Integer.class, org, projectId); if (count == null || count == 0) throw new IllegalArgumentException("Project not found"); }
  private DeliveryView findDelivery(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.query("SELECT * FROM forgecore.fc_delivery WHERE organization_id = ? AND id = ?", (rs, row) -> delivery(rs), org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Delivery not found")); }
  private EnvironmentView findEnvironment(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.query("SELECT * FROM forgecore.fc_deployment_environment WHERE organization_id = ? AND id = ?", (rs, row) -> environment(rs), org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Environment not found")); }
  private DeploymentView findDeployment(JdbcTemplate jdbc, UUID org, UUID id) { return jdbc.query("SELECT * FROM forgecore.fc_deployment_record WHERE organization_id = ? AND id = ?", (rs, row) -> deployment(rs), org, id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Deployment not found")); }
  private EnvironmentView environment(ResultSet rs) throws SQLException { return new EnvironmentView(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getString("environment_code"), rs.getString("name"), rs.getString("environment_type"), rs.getString("deployment_target"), rs.getString("secret_ref"), readMap(rs.getString("policy")), rs.getString("status")); }
  private DeliveryView delivery(ResultSet rs) throws SQLException { return new DeliveryView(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getObject("run_id", UUID.class), rs.getObject("repository_id", UUID.class), rs.getObject("environment_id", UUID.class), rs.getString("source_branch"), rs.getString("target_branch"), rs.getString("commit_sha"), (Long) rs.getObject("merge_request_iid"), rs.getString("merge_request_url"), (Long) rs.getObject("pipeline_id"), rs.getString("pipeline_url"), rs.getString("version_tag"), rs.getString("deployment_reference"), rs.getString("status"), rs.getObject("release_approved_by", UUID.class), rs.getTimestamp("release_approved_at") == null ? null : rs.getTimestamp("release_approved_at").toInstant(), readMap(rs.getString("summary")), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant()); }
  private DeploymentView deployment(ResultSet rs) throws SQLException { java.sql.Timestamp completed = rs.getTimestamp("completed_at"); return new DeploymentView(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getObject("delivery_id", UUID.class), rs.getObject("environment_id", UUID.class), rs.getString("status"), rs.getString("external_id"), rs.getString("release_version"), rs.getObject("rollback_of", UUID.class), readMap(rs.getString("details")), completed == null ? null : completed.toInstant(), rs.getTimestamp("created_at").toInstant()); }
  private Map<String,Object> readMap(String value) { if (value == null || value.isBlank()) return Map.of(); try { return json.readValue(value, MAP); } catch (Exception ex) { throw new IllegalStateException(ex); } }
  private String write(Object value) { try { return json.writeValueAsString(value == null ? Map.of() : value); } catch (Exception ex) { throw new IllegalArgumentException(ex); } }
  private static UUID asUuid(Object value) { return value instanceof UUID id ? id : null; }
  private void outbox(JdbcTemplate jdbc, UUID org, UUID aggregate, String type, Map<String,Object> payload) { jdbc.update("INSERT INTO forgecore.fc_outbox_event(id, organization_id, aggregate_type, aggregate_id, event_type, payload) VALUES (?, ?, 'delivery', ?, ?, ?::jsonb)", UUID.randomUUID(), org, aggregate, type, write(payload)); }
  private void audit(JdbcTemplate jdbc, UUID org, UUID project, UUID user, String action, String type, UUID id, UUID runId, Map<String,Object> metadata) { jdbc.update("INSERT INTO forgecore.fc_audit_event(organization_id, project_id, actor_type, actor_id, action, resource_type, resource_id, run_id, metadata) VALUES (?, ?, 'user', ?, ?, ?, ?, ?, ?::jsonb)", org, project, user, action, type, id, runId, write(metadata)); }
  private static boolean blank(String value) { return value == null || value.isBlank(); }
  private record PipelineContext(DeliveryView delivery, String instanceUrl, long gitlabProjectId, String secretRef) {}
  private record CreateContext(UUID projectId, String instanceUrl, long gitlabProjectId, String secretRef) {}
  private record Claim(UUID deliveryId, CreateContext context, boolean claimed) {}
  private record DeployContext(UUID deploymentId, DeliveryView delivery, EnvironmentView environment) {}
  private record RollbackContext(UUID deploymentId, DeliveryView delivery, DeploymentView last, EnvironmentView environment) {}
  public record EnvironmentView(UUID id, UUID projectId, String environmentCode, String name, String environmentType, String deploymentTarget, String secretRef, Map<String,Object> policy, String status) {}
  public record DeliveryView(UUID id, UUID projectId, UUID runId, UUID repositoryId, UUID environmentId, String sourceBranch, String targetBranch, String commitSha, Long mergeRequestIid, String mergeRequestUrl, Long pipelineId, String pipelineUrl, String versionTag, String deploymentReference, String status, UUID releaseApprovedBy, Instant releaseApprovedAt, Map<String,Object> summary, Instant createdAt, Instant updatedAt) { public boolean releaseApproved() { return releaseApprovedBy != null && releaseApprovedAt != null; } }
  public record DeploymentView(UUID id, UUID projectId, UUID deliveryId, UUID environmentId, String status, String externalId, String releaseVersion, UUID rollbackOf, Map<String,Object> details, Instant completedAt, Instant createdAt) {}
  public record EnvironmentRequest(UUID projectId, String environmentCode, String name, String environmentType, String deploymentTarget, String secretRef, Map<String,Object> policy) {}
  public record CreateDelivery(UUID runId, UUID repositoryId, String sourceBranch, String targetBranch, String title, String description, Boolean createMergeRequest) {}
  public record DeployRequest(UUID environmentId, String versionTag) {}
  public record TriggerPipelineRequest(String ref, Map<String,String> variables) {}
  public record ReleaseApprovalRequest(boolean approved, String comment) {}
  public record CompleteDeployment(String status, String externalId, String message) {}
}

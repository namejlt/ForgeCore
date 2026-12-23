package com.forgecore.app.integration;
import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.agent.AgentService;
import com.forgecore.app.annotation.AnnotationService;
import com.forgecore.app.approval.ApprovalService;
import com.forgecore.app.artifact.ArtifactService;
import com.forgecore.app.catalog.CatalogService;
import com.forgecore.app.catalog.ToolGatewayService;
import com.forgecore.app.delivery.DeliveryService;
import com.forgecore.app.delivery.ReleaseReceipt;
import com.forgecore.app.executor.AgentExecutionService;
import com.forgecore.app.executor.GitWorkspaceService;
import com.forgecore.app.workflow.temporal.SopActivities;
import com.forgecore.app.workflow.temporal.SopActivitiesImpl;
import com.forgecore.runner.RunnerResult;
import com.forgecore.runner.RunnerTask;
import com.forgecore.app.delivery.ReleaseTargetAdapter;
import com.forgecore.app.delivery.ReleaseRequest;
import com.forgecore.app.executor.RunnerLauncher;
import com.forgecore.app.gitlab.GitLabMergeRequest;
import com.forgecore.app.gitlab.GitLabPipeline;
import com.forgecore.app.gitlab.GitLabPort;
import com.forgecore.app.gitlab.GitLabWebhookService;
import com.forgecore.app.governance.GovernanceService;
import com.forgecore.app.identity.IdentityService;
import com.forgecore.app.knowledge.KnowledgeService;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.app.project.ProjectService;
import com.forgecore.app.project.RepositoryService;
import com.forgecore.app.quality.CodeReviewService;
import com.forgecore.app.quality.QualityService;
import com.forgecore.app.requirement.RequirementAttachmentService;
import com.forgecore.app.requirement.RequirementService;
import com.forgecore.app.run.RunService;
import com.forgecore.app.security.IdempotencyConflictException;
import com.forgecore.app.security.MultipartIdempotencyService;
import com.forgecore.app.security.ProjectAccessService;
import com.forgecore.app.storage.FilesystemObjectStorage;
import com.forgecore.app.task.DevelopmentTaskService;
import com.forgecore.app.workflow.WorkflowService;
import com.forgecore.domain.workflow.*;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
class CoreFlowIntegrationTest {
  @Test void coreServicesRunAgainstRealPostgresAndKeepRecordsConsistent(@TempDir Path tempDir) throws Exception {
    try (EmbeddedPostgres pg = EmbeddedPostgres.builder().start()) {
      JdbcTemplate jdbc = new JdbcTemplate(pg.getPostgresDatabase());
      // V004 needs the optional pgvector extension; text-only indexing is tested here and V004 has its own CI image.
      for (String migration : List.of("V001__forgecore_core_schema.sql", "V002__row_level_security.sql", "V003__local_identity_and_approval.sql", "V004__knowledge_pgvector.sql", "V005__quality_delivery_and_gitlab.sql", "V006__function_search_path_hardening.sql", "V007__requirement_attachments.sql", "V008__loopforge_workspace.sql")) jdbc.execute(new ClassPathResource("db/migration/" + migration).getContentAsString(StandardCharsets.UTF_8));
      TenantDatabase db = new TenantDatabase(jdbc, new TransactionTemplate(new DataSourceTransactionManager(pg.getPostgresDatabase())));
      ObjectMapper json = new ObjectMapper().findAndRegisterModules();
      var passwords = new org.springframework.security.crypto.password.PasswordEncoder() { public String encode(CharSequence raw) { return "encoded:" + raw; } public boolean matches(CharSequence raw, String encoded) { return encoded.equals("encoded:" + raw); } };
      UUID org = UUID.randomUUID(), admin = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_organization(id, code, name, status) VALUES (?, 'CORE', 'Core Test', 'active')", org);
      jdbc.update("INSERT INTO forgecore.fc_user(id, organization_id, username, display_name, email, status) VALUES (?, ?, 'admin', 'Admin', 'admin@test.local', 'active')", admin, org);
      UUID role = UUID.randomUUID(); jdbc.update("INSERT INTO forgecore.fc_role(id, organization_id, role_code, name, description, is_system) VALUES (?, ?, 'ADMIN', 'Admin', 'test', true)", role, org);
      jdbc.update("INSERT INTO forgecore.fc_user_role(id, organization_id, user_id, role_id) VALUES (?, ?, ?, ?)", UUID.randomUUID(), org, admin, role);

      ProjectService projects = new ProjectService(db);
      Map<String,Object> project = projects.create(org, admin, new ProjectService.ProjectRequest("core", "Core project", "test", "main"));
      UUID projectId = (UUID) project.get("id");
      assertThat(jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_project_member WHERE project_id = ? AND user_id = ?", Integer.class, projectId, admin)).isEqualTo(1);
      project = projects.update(org, admin, projectId, new ProjectService.UpdateProject("Core project v2", "updated", "active", "main", Map.of("framework", "Vue 3"), Map.of("language", "Java 21"), Map.of("database", "PostgreSQL"), Map.of("build", "maven"), "Run unit tests before merge", Map.of("retentionDays", 30)));
      assertThat(project.get("frontendStack")).isInstanceOf(Map.class); assertThat(project.get("developmentRules")).isEqualTo("Run unit tests before merge");

      IdentityService identity = new IdentityService(db, passwords, json);
      var developerRole = identity.createRole(org, admin, new IdentityService.CreateRole("DEVELOPER", "Developer", "project developer", List.of("project.read", "requirement.read")));
      assertThat(developerRole.permissions()).containsExactlyInAnyOrder("project.read", "requirement.read");
      var reviewerUser = identity.createUser(org, admin, new IdentityService.CreateUser("reviewer", "Reviewer", "reviewer@test.local", "password123", false, List.of("DEVELOPER")));
      UUID reviewer = reviewerUser.id(); assertThat(reviewerUser.roles()).contains("DEVELOPER");
      identity.assignRole(org, admin, reviewer, "DEVELOPER");
      identity.addProjectMember(org, admin, projectId, new IdentityService.AddMember(reviewer, "developer"));
      assertThat(identity.users(org)).extracting(IdentityService.UserView::username).contains("admin", "reviewer");
      var extraUser = identity.createUser(org, admin, new IdentityService.CreateUser("extra", "Extra User", "extra@test.local", "password123", false, List.of("DEVELOPER")));
      assertThat(identity.updateUser(org, admin, extraUser.id(), new IdentityService.UpdateUser("Extra Updated", "extra@test.local")).displayName()).isEqualTo("Extra Updated");
      assertThat(identity.setUserStatus(org, admin, extraUser.id(), "disabled").status()).isEqualTo("disabled");
      var dept = identity.createDepartment(org, admin, new IdentityService.CreateDepartment(null, "ENG", "Engineering")); assertThat(identity.setDepartmentStatus(org, admin, dept.id(), "disabled").status()).isEqualTo("disabled");
      assertThat(identity.updateOrganization(org, admin, new IdentityService.OrganizationUpdate("Core Test Org", "active", Map.of("region", "cn"))).settings()).containsEntry("region", "cn");
      CatalogService catalog = new CatalogService(db, json);
      var provider = catalog.createProvider(org, admin, new CatalogService.ProviderRequest("openai", "OpenAI", "openai_compatible", "https://example.test", "env:TEST_KEY", Map.of()));
      var model = catalog.createModel(org, admin, new CatalogService.ModelRequest(provider.id(), "gpt-test", "GPT Test", 128000, 4096, Map.of(), Map.of(), Map.of()));
      catalog.createTool(org, admin, new CatalogService.ToolRequest("git", "Git", "git", "repository tool", Map.of(), Map.of(), null, Map.of()));
      assertThat(catalog.providerHealth(org, provider.id()).secretConfigured()).isTrue();

      Path bareRepository = createBareRepository(tempDir.resolve("repo"));
      RepositoryService repositories = new RepositoryService(db, new StubGitLab());
      var repository = repositories.link(org, admin, projectId, new RepositoryService.LinkRepository("https://gitlab.example.test", 42, "team", "team/core", bareRepository.toString(), "https://gitlab.example.test/team/core", "main", "env:TEST_GITLAB", null, "primary", true));
      var repositoryCheck = repositories.check(org, admin, projectId, repository.id()); assertThat(repositoryCheck.reachable()).isTrue(); assertThat(repositoryCheck.status()).isEqualTo("active");

      AgentService agents = new AgentService(db, json);
      UUID agentId = (UUID) agents.create(org, admin, new AgentService.AgentRequest(projectId, "analyst", "Analyst", "product", "test agent")).get("id");
      UUID agentVersionId = (UUID) agents.createVersion(org, admin, agentId, new AgentService.VersionRequest("cli", model.id(), "You are an analyst", Map.of(), Map.of(), List.of("git"), Map.of(), Map.of("cliKind", "codex"), Map.of("maxTokens", 1000))).get("id");
      agents.publishVersion(org, admin, agentId, agentVersionId);
      ToolGatewayService toolGateway = new ToolGatewayService(db); assertThat(toolGateway.authorize(org, admin, projectId, agentVersionId, "git", "read").allowed()).isTrue(); assertThat(toolGateway.authorize(org, admin, projectId, agentVersionId, "shell", "execute").allowed()).isFalse();

      WorkflowService workflows = new WorkflowService(db, json);
      UUID workflowId = (UUID) workflows.create(org, admin, new WorkflowService.CreateWorkflow(projectId, "delivery", "Delivery", "product_delivery", "test")).get("id");
      WorkflowGraph graph = new WorkflowGraph(List.of(
        new WorkflowNode("start", NodeType.START, null, 30, null, Map.of()),
        new WorkflowNode("prd", NodeType.AGENT, agentVersionId, 300, 1000L, Map.of("outputArtifactType", "requirement_prd", "artifactKey", "prd.main")),
        new WorkflowNode("approve", NodeType.HUMAN_GATE, null, 30, null, Map.of("approvalCode", "G01", "approvalType", "business")),
        new WorkflowNode("end", NodeType.END, null, 30, null, Map.of())
      ), List.of(new WorkflowEdge("start", "prd", null), new WorkflowEdge("prd", "approve", null), new WorkflowEdge("approve", "end", null)));
      UUID workflowVersionId = (UUID) workflows.createVersion(org, admin, workflowId, new WorkflowService.VersionRequest("1.0", graph)).get("id");
      assertThat(workflows.validate(org, workflowVersionId).valid()).isTrue();
      workflows.publish(org, admin, workflowVersionId);
      assertThat(workflows.diff(org, workflowId, workflowVersionId, workflowVersionId).get("changed")).isEqualTo(false);
      assertThat(workflows.rollback(org, admin, workflowId, workflowVersionId).get("status")).isEqualTo("draft");

      RunService runs = new RunService(db, json);
      RequirementService requirements = new RequirementService(db, json, runs);
      UUID requirementId = (UUID) requirements.create(org, admin, new RequirementService.CreateRequirement(projectId, "REQ-1", "Login improvement", "feature", "high", Map.of("description", "Improve login"))).requirement().id();
      var analysis = requirements.analyze(org, admin, requirementId, new RequirementService.AnalyzeRequest("standard_prd_analysis", workflowVersionId, Map.of("scope", "core")));
      assertThat(analysis.runId()).isNotNull();
      assertThat(runs.get(org, analysis.runId()).get("status")).isEqualTo("queued");
      assertThat(runs.reconcile(org, admin, analysis.runId())).containsKeys("status", "recommendedAction", "consistent");

      FilesystemObjectStorage storage = new FilesystemObjectStorage(tempDir.resolve("artifacts").toString());
      ArtifactService artifacts = new ArtifactService(db, storage, json);
      QualityService quality = new QualityService(db, json);
      RunnerLauncher runner = (RunnerTask task, java.time.Duration timeout) -> new RunnerResult(0, false, "session-1", "{\"prdMarkdown\":\"# Generated PRD\"}", List.of(), Map.of("input_tokens", 100, "output_tokens", 50, "cost_amount", 0.0123), "");
      GitWorkspaceService workspaces = new GitWorkspaceService(db, ref -> "dummy-token", tempDir.resolve("workspaces").toString());
      AgentExecutionService agentExecution = new AgentExecutionService(db, json, runner, workspaces, artifacts, quality, requirements);
      ApprovalService approvals = new ApprovalService(db, json);
      SopActivitiesImpl sopActivities = new SopActivitiesImpl(db, json, agentExecution, approvals);
      var snapshot = sopActivities.loadRunSnapshot(org, analysis.runId());
      assertThat(snapshot.nodes()).extracting(SopActivities.NodeTask::key).containsExactly("start", "prd", "approve", "end");
      assertThat(snapshot.nodes().get(1).config()).containsEntry("outputArtifactType", "requirement_prd").containsKey("timeoutSeconds");
      UUID approvalId = sopActivities.createApproval(org, analysis.runId(), "approve", "G01", "business", 0);
      assertThat(sopActivities.createApproval(org, analysis.runId(), "approve", "G01", "business", 0)).isEqualTo(approvalId);
      sopActivities.recordNodeFeedback(org, analysis.runId(), "prd", "Please add acceptance criteria");
      assertThat(jdbc.queryForObject("SELECT input_snapshot->>'feedback' FROM forgecore.fc_workflow_run WHERE id = ?", String.class, analysis.runId())).isEqualTo("Please add acceptance criteria");
      var executed = agentExecution.execute(org, new SopActivities.NodeTask(org, analysis.runId(), "prd", "agent", agentVersionId, Map.of("outputArtifactType", "requirement_prd", "artifactKey", "prd.agent", "artifactName", "Generated PRD", "timeoutSeconds", 300)));
      assertThat(executed.status()).withFailMessage("Agent execution failed: " + executed.output()).isEqualTo("succeeded");
      assertThat(artifacts.list(org, projectId, "prd.agent", null)).hasSize(1);
      assertThat(jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_model_usage WHERE organization_id = ? AND run_id = ?", Integer.class, org, analysis.runId())).isEqualTo(1);
      assertThat(jdbc.queryForObject("SELECT total_tokens FROM forgecore.fc_workflow_run WHERE organization_id = ? AND id = ?", Long.class, org, analysis.runId())).isEqualTo(150L);
      RunnerLauncher timeoutRunner = (RunnerTask task, java.time.Duration timeout) -> new RunnerResult(124, true, "session-timeout", "", List.of(), Map.of(), "MCP context7 authentication warning");
      AgentExecutionService timeoutAgents = new AgentExecutionService(db, json, timeoutRunner, workspaces, artifacts, quality, requirements);
      var timedOut = timeoutAgents.execute(org, new SopActivities.NodeTask(org, analysis.runId(), "timeout-agent", "agent", agentVersionId, Map.of("timeoutSeconds", 12)));
      assertThat(timedOut.status()).isEqualTo("failed");
      assertThat(String.valueOf(timedOut.output().get("message"))).contains("timed out after 12 seconds").contains("MCP context7 authentication warning");
      assertThat(timedOut.output()).containsEntry("timedOut", true).containsEntry("timeoutSeconds", 12L);
      assertThat(jdbc.queryForObject("SELECT error_code FROM forgecore.fc_node_execution WHERE run_id = ? AND node_key = 'timeout-agent'", String.class, analysis.runId())).isEqualTo("CLI_TIMEOUT");
      Path secondBare = createBareRepository(tempDir.resolve("repo2"));
      var secondRepository = repositories.link(org, admin, projectId, new RepositoryService.LinkRepository("https://gitlab.example.test", 43, "team", "team/core-ui", secondBare.toString(), "https://gitlab.example.test/team/core-ui", "main", "env:TEST_GITLAB", null, "frontend", false));
      var multiWorkspace = workspaces.prepare(org, projectId, UUID.randomUUID(), UUID.randomUUID(), List.of(repository.id(), secondRepository.id()));
      assertThat(multiWorkspace.repositories()).hasSize(2);
      assertThat(multiWorkspace.repositories()).allSatisfy(r -> assertThat(Files.exists(r.path().resolve(".git"))).isTrue());
      var multiFinalized = workspaces.finalizeRun(multiWorkspace, UUID.randomUUID());
      assertThat(multiFinalized.repositories()).hasSize(2); assertThat(multiFinalized.pushed()).isFalse();
      repositories.unlink(org, admin, projectId, secondRepository.id()); assertThat(repositories.list(org, projectId)).hasSize(1);
      var artifact = artifacts.create(org, admin, projectId, requirementId, analysis.runId(), null, "requirement_prd", "prd.main", "PRD", "text/markdown", "# PRD".getBytes(StandardCharsets.UTF_8), Map.of("prdMarkdown", "# PRD"), "prd");
      assertThat(artifacts.content(org, artifact.id()).bytes()).isEqualTo("# PRD".getBytes(StandardCharsets.UTF_8));
      assertThat(artifacts.versions(org, artifact.id())).hasSize(1);
      RequirementAttachmentService attachmentService = new RequirementAttachmentService(db, storage);
      var attachment = attachmentService.upload(org, admin, requirementId, "requirements.txt", "text/plain", "acceptance criteria".getBytes(StandardCharsets.UTF_8));
      assertThat(attachmentService.list(org, requirementId)).hasSize(1); assertThat(new String(attachmentService.content(org, requirementId, attachment.id()).bytes(), StandardCharsets.UTF_8)).isEqualTo("acceptance criteria");
      attachmentService.delete(org, admin, requirementId, attachment.id()); assertThat(attachmentService.list(org, requirementId)).isEmpty();
      assertThat(requirements.get(org, requirementId).versions().stream().anyMatch(v -> v.versionNo() == 2 && v.prdMarkdown().contains("Generated PRD"))).isTrue();
      assertThat(requirements.compareVersions(org, requirementId, 1, 2).changedFields()).contains("prdMarkdown", "prdJson");
      var another = requirements.create(org, admin, new RequirementService.CreateRequirement(projectId, "REQ-2", "Temporary requirement", "bug", "low", Map.of("description", "cancel me"))); assertThat(requirements.terminate(org, admin, another.requirement().id(), "cancelled by test").status()).isEqualTo("cancelled");

      DevelopmentTaskService tasks = new DevelopmentTaskService(db, json);
      var planned = tasks.createPlan(org, admin, projectId, requirementId, List.of(new DevelopmentTaskService.TaskRequest("api", "API", "Implement API", "backend", "high", List.of(), List.of(), List.of("tests"), agentId, repository.id(), "feat/api"), new DevelopmentTaskService.TaskRequest("ui", "UI", "Implement UI", "frontend", "medium", List.of("api"), List.of(), List.of("screens"), null, repository.id(), "feat/ui")));
      assertThat(planned).hasSize(2);
      assertThat(planned.get(1).dependencies()).containsExactly("api");
      assertThat(tasks.retry(org, admin, planned.get(0).id()).status()).isEqualTo("pending");

      var rule = quality.upsertRule(org, admin, new QualityService.RuleRequest(projectId, "unit-tests", "Unit Tests", "test", "blocker", Map.of(), true, true));
      var check = quality.recordCheck(org, admin, new QualityService.CheckRequest(projectId, analysis.runId(), null, rule.id(), "unit-tests", "failed", true, "failing", null, Map.of()));
      assertThat(quality.report(org, analysis.runId()).gatePassed()).isFalse();
      var waiver = quality.waive(org, admin, check.id(), new QualityService.WaiverRequest("known issue", Instant.now().plusSeconds(3600)));
      assertThat(waiver.id()).isNotNull();
      assertThat(quality.report(org, analysis.runId()).gatePassed()).isTrue();
      var testCase = quality.createTestCase(org, admin, new QualityService.TestCaseRequest(projectId, requirementId, "TC-1", "Login", "api", "none", List.of("call"), Map.of("ok", true), null));
      quality.recordExecution(org, admin, new QualityService.ExecutionRequest(projectId, analysis.runId(), testCase.id(), "api", "passed", 10L, null, null, Map.of(), Instant.now(), Instant.now().plusMillis(10)));

      assertThat(approvals.pending(org, admin, false)).extracting(m -> m.get("id")).contains(approvalId);
      var approvalContext = approvals.detail(org, approvalId);
      assertThat(approvalContext).containsKeys("approval", "run", "project", "requirement", "workflow", "nodes", "artifacts", "history");
      assertThat(approvalContext.get("workflow")).isInstanceOf(java.util.Map.class);
      assertThat(approvalContext.get("nodes")).isInstanceOf(java.util.List.class);
      jdbc.update("UPDATE forgecore.fc_approval SET due_at = now() - interval '1 minute' WHERE id = ?", approvalId);
      assertThat(approvals.escalateOverdue(org)).isEqualTo(1);
      var requestedInfo = approvals.decide(org, admin, false, approvalId, new ApprovalService.DecideRequest("provide_information", "need detail", null, null, null, "Need acceptance detail", null, null));
      assertThat(requestedInfo.get("status")).isEqualTo("information_required");
      assertThat(approvals.pending(org, admin, false)).extracting(m -> m.get("id")).contains(approvalId);
      var responded = approvals.respondInformation(org, admin, false, approvalId, new ApprovalService.InformationRequest("Acceptance detail supplied"));
      assertThat(responded.get("status")).isEqualTo("pending");
      var decided = approvals.decide(org, admin, false, approvalId, new ApprovalService.DecideRequest("approve", "ok", null, null, null, null, null, null));
      assertThat(decided.get("status")).isEqualTo("approved");

      CodeReviewService reviews = new CodeReviewService(db, json);
      var review = reviews.create(org, admin, new CodeReviewService.CreateReview(projectId, analysis.runId(), planned.get(0).id(), null, admin, reviewer));
      assertThat(review.status()).isEqualTo("pending");
      assertThat(reviews.decide(org, reviewer, review.id(), new CodeReviewService.Decide("approved", "LGTM")).status()).isEqualTo("approved");

      DeliveryService deliveries = new DeliveryService(db, json, new StubGitLab(), new StubRelease());
      var environment = deliveries.createEnvironment(org, admin, new DeliveryService.EnvironmentRequest(projectId, "prod", "Production", "production", "http://release.test/prod", "env:RELEASE", Map.of()));
      var delivery = deliveries.createDelivery(org, admin, new DeliveryService.CreateDelivery(analysis.runId(), repository.id(), "feature/core", "main", "Core delivery", "desc", true));
      assertThat(delivery.status()).isEqualTo("pr_open");
      assertThat(deliveries.triggerPipeline(org, admin, delivery.id(), new DeliveryService.TriggerPipelineRequest("feature/core", Map.of("ENV", "test"))).status()).isEqualTo("pipeline_running");
      GitLabWebhookService webhooks = new GitLabWebhookService(db, json, ref -> "hook-secret", "env:HOOK", "");
      String pipelinePayload = "{\"object_kind\":\"pipeline\",\"project\":{\"id\":42},\"object_attributes\":{\"id\":99,\"status\":\"success\",\"url\":\"https://gitlab.example.test/pipeline/99\",\"sha\":\"abc123\",\"ref\":\"feature/core\"}}";
      var webhook = webhooks.receive("hook-secret", "Pipeline Hook", "evt-pipeline-99", pipelinePayload);
      var duplicate = webhooks.receive("hook-secret", "Pipeline Hook", "evt-pipeline-99", pipelinePayload);
      assertThat(webhook.accepted()).isTrue(); assertThat(webhook.duplicate()).isFalse(); assertThat(duplicate.duplicate()).isTrue();
      assertThat(deliveries.get(org, delivery.id()).status()).isEqualTo("ready_for_acceptance");
      assertThat(deliveries.accept(org, admin, delivery.id()).status()).isEqualTo("accepted");
      assertThat(deliveries.approveRelease(org, admin, delivery.id(), new DeliveryService.ReleaseApprovalRequest(true, "ship")).status()).isEqualTo("release_pending");
      var deployment = deliveries.deploy(org, admin, delivery.id(), new DeliveryService.DeployRequest(environment.id(), "v1"));
      assertThat(deployment.status()).isEqualTo("requested");
      assertThat(deliveries.completeDeployment(org, admin, deployment.id(), new DeliveryService.CompleteDeployment("succeeded", "ext-1", "ok")).status()).isEqualTo("succeeded");
      assertThat(deliveries.get(org, delivery.id()).status()).isEqualTo("deployed");
      assertThat(deliveries.rollback(org, admin, delivery.id()).status()).isEqualTo("rolled_back");
      assertThat(deliveries.report(org, delivery.id()).get("productionReleaseApproved")).isEqualTo(true); assertThat((List<?>) deliveries.report(org, delivery.id()).get("deployments")).hasSizeGreaterThanOrEqualTo(2);

      KnowledgeService knowledge = new KnowledgeService(db, storage, json, Optional.empty());
      var document = knowledge.register(org, admin, projectId, "Architecture", "manual", null, "The login service validates credentials and returns a session token.", Map.of(), null, Map.of("source", "test"), "arch.md");
      assertThat(document.indexingStatus()).isEqualTo("indexed");
      var hits = knowledge.search(org, projectId, "session token", 5, null, null);
      assertThat(hits.hits()).isNotEmpty();
      var restrictedDocument = knowledge.register(org, admin, projectId, "Restricted", "manual", null, "restricted token for admins only", Map.of("roles", List.of("ADMIN")), null, Map.of(), "restricted.txt");
      assertThat(knowledge.search(org, projectId, "restricted token", 5, null, null).hits()).isNotEmpty();
      assertThat(knowledge.search(org, projectId, "restricted token", 5, null, null, reviewer, false).hits()).isEmpty();
      knowledge.expire(org, admin, restrictedDocument.id());
      assertThat(knowledge.reindex(org, document.id()).indexingStatus()).isEqualTo("indexed");
      assertThat(knowledge.expire(org, admin, document.id()).indexingStatus()).isEqualTo("expired");
      assertThat(knowledge.search(org, projectId, "session token", 5, null, null).hits()).isEmpty();

      AnnotationService annotations = new AnnotationService(db); var annotation = annotations.create(org, admin, projectId, new AnnotationService.CreateAnnotation("requirement", requirementId, "Clarify acceptance criteria", Map.of("line", 12))); assertThat(annotations.list(org, projectId, "requirement", requirementId)).extracting(AnnotationService.AnnotationView::content).contains("Clarify acceptance criteria");
      MultipartIdempotencyService multipartIdempotency = new MultipartIdempotencyService(db, json); AtomicInteger actionCalls = new AtomicInteger();
      String idemFirst = multipartIdempotency.execute(org, admin, "POST:/test/upload", "multipart-key-1", "hash-a", String.class, () -> { actionCalls.incrementAndGet(); return "stored"; });
      String idemReplay = multipartIdempotency.execute(org, admin, "POST:/test/upload", "multipart-key-1", "hash-a", String.class, () -> { actionCalls.incrementAndGet(); return "changed"; });
      assertThat(idemFirst).isEqualTo("stored"); assertThat(idemReplay).isEqualTo("stored"); assertThat(actionCalls).hasValue(1);
      assertThatThrownBy(() -> multipartIdempotency.execute(org, admin, "POST:/test/upload", "multipart-key-1", "hash-b", String.class, () -> "other")).isInstanceOf(IdempotencyConflictException.class);
 String longOperation = "POST:/api/v1/requirements/" + UUID.randomUUID() + "/attachments/long-scope-verification"; String longFirst = multipartIdempotency.execute(org, admin, longOperation, "multipart-long-1", "hash-long", String.class, () -> "long-stored"); String longReplay = multipartIdempotency.execute(org, admin, longOperation, "multipart-long-1", "hash-long", String.class, () -> "changed"); assertThat(longFirst).isEqualTo("long-stored"); assertThat(longReplay).isEqualTo("long-stored");
 assertThat(MultipartIdempotencyService.multipartHash("context", new byte[] {1, 2, 3})).hasSize(64);
      GovernanceService governance = new GovernanceService(db);
      assertThat(governance.auditEvents(org, projectId, analysis.runId(), null, 100)).isNotEmpty();
      assertThat(governance.cost(org, projectId, null, null).totalCost()).isEqualByComparingTo("0.0123");
      assertThat(governance.throughput(org, projectId, null, null).statuses()).isNotEmpty();

      assertThat(jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_workflow_run WHERE organization_id = ? AND project_id = ?", Integer.class, org, projectId)).isEqualTo(1);
      UUID cancelledApprovalId = approvals.createPending(org, analysis.runId(), "approve", "G01", "business", 1);
      runs.transition(org, admin, analysis.runId(), "cancel");
      assertThat(runs.get(org, analysis.runId()).get("status")).isEqualTo("cancelled");
      assertThat(approvals.pending(org, admin, false)).extracting(m -> m.get("id")).doesNotContain(cancelledApprovalId);
      assertThat(jdbc.queryForObject("SELECT status FROM forgecore.fc_approval WHERE organization_id = ? AND id = ?", String.class, org, cancelledApprovalId)).isEqualTo("cancelled");
      assertThat(jdbc.queryForObject("SELECT status FROM forgecore.fc_node_execution WHERE organization_id = ? AND run_id = ? AND node_key = 'approve'", String.class, org, analysis.runId())).isEqualTo("cancelled");
      UUID outsider = UUID.randomUUID(); jdbc.update("INSERT INTO forgecore.fc_user(id, organization_id, username, display_name, email, status) VALUES (?, ?, 'outsider', 'Outsider', 'outsider@test.local', 'active')", outsider, org);
      ProjectAccessService access = new ProjectAccessService(db);
      AbstractAuthenticationToken adminAuth = auth(org, admin, List.of("ADMIN")), memberAuth = auth(org, reviewer, List.of()), outsiderAuth = auth(org, outsider, List.of());
      assertThat(access.can(adminAuth, projectId)).isTrue(); assertThat(access.can(memberAuth, projectId)).isTrue(); assertThat(access.can(outsiderAuth, projectId)).isFalse(); assertThat(access.canCreateRun(memberAuth, projectId)).isTrue(); assertThat(access.canManageProject(memberAuth, projectId)).isFalse(); assertThat(access.canCreateRun(outsiderAuth, projectId)).isFalse();
      assertThat(access.canRequirement(memberAuth, requirementId)).isTrue(); assertThat(access.canRun(memberAuth, analysis.runId())).isTrue(); assertThat(access.canAgent(memberAuth, agentId)).isTrue(); assertThat(access.canWorkflowVersion(memberAuth, workflowVersionId)).isTrue(); assertThat(access.canArtifact(memberAuth, artifact.id())).isTrue(); assertThat(access.canDocument(memberAuth, document.id())).isTrue(); assertThat(access.canReview(memberAuth, review.id())).isTrue(); assertThat(access.canDelivery(memberAuth, delivery.id())).isTrue(); assertThat(access.canApproval(memberAuth, approvalId)).isTrue();
      assertThat(access.canRequirement(outsiderAuth, requirementId)).isFalse(); assertThat(access.canApproval(outsiderAuth, approvalId)).isFalse();
    }
  }
  private static AbstractAuthenticationToken auth(UUID org, UUID user, List<String> roles) { Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject(user.toString()).claim("org_id", org.toString()).claim("roles", roles).build(); return new JwtAuthenticationToken(jwt, roles.stream().map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList(), user.toString()); }
  private static Path createBareRepository(Path root) throws Exception {
    Path source = root.resolve("source"); Path bare = root.resolve("bare.git"); Files.createDirectories(source);
    run("git", "init", "-b", "main", source.toString()); run("git", "-C", source.toString(), "config", "user.email", "test@forgecore.local"); run("git", "-C", source.toString(), "config", "user.name", "ForgeCore Test");
    Files.writeString(source.resolve("README.md"), "# test\n", StandardCharsets.UTF_8); run("git", "-C", source.toString(), "add", "."); run("git", "-C", source.toString(), "commit", "-m", "initial"); run("git", "clone", "--bare", source.toString(), bare.toString());
    return bare;
  }
  private static void run(String... command) throws Exception {
    Process process = new ProcessBuilder(command).redirectErrorStream(true).start(); StringBuilder output = new StringBuilder(); try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(process.getInputStream()))) { String line; while ((line = reader.readLine()) != null) output.append(line).append('\n'); }
    if (!process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS) || process.exitValue() != 0) throw new IllegalStateException("Command failed: " + String.join(" ", command) + "\n" + output);
  }
  private static final class StubGitLab implements GitLabPort {
    public GitLabMergeRequest createMergeRequest(String instanceUrl, long projectId, String secretRef, String source, String target, String title, String description) { return new GitLabMergeRequest(7L, "https://gitlab.example.test/mr/7", "opened", source, target, "abc123", "mergeable"); }
    public GitLabMergeRequest getMergeRequest(String instanceUrl, long projectId, String secretRef, long iid) { return createMergeRequest(instanceUrl, projectId, secretRef, "s", "t", "title", "desc"); }
    public GitLabPipeline triggerPipeline(String instanceUrl, long projectId, String secretRef, String ref, Map<String,String> variables) { return new GitLabPipeline(1L, "https://gitlab.example.test/pipeline/1", "success", "abc123", ref); }
    public GitLabPipeline getPipeline(String instanceUrl, long projectId, String secretRef, long pipelineId) { return triggerPipeline(instanceUrl, projectId, secretRef, "main", Map.of()); }
  }
  private static final class StubRelease implements ReleaseTargetAdapter {
    public ReleaseReceipt request(ReleaseRequest request) { return new ReleaseReceipt("dep-" + request.deploymentId(), "requested", "https://release.example.test/" + request.deploymentId(), "queued"); }
    public ReleaseReceipt rollback(ReleaseRequest request) { return new ReleaseReceipt("rb-" + request.deploymentId(), "rolled_back", null, "rolled back"); }
  }
}

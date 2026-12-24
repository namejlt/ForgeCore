package com.forgecore.app.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.app.run.RunService;
import com.forgecore.domain.workflow.NodeType;
import com.forgecore.domain.workflow.WorkflowEdge;
import com.forgecore.domain.workflow.WorkflowGraph;
import com.forgecore.domain.workflow.WorkflowNode;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class RunRetryIntegrationTest {
  @Test void retryRewindsSelectedNodeAndAllDescendants() throws Exception {
    try (EmbeddedPostgres pg = EmbeddedPostgres.builder().start()) {
      JdbcTemplate jdbc = new JdbcTemplate(pg.getPostgresDatabase());
      for (String migration : List.of(
          "V001__forgecore_core_schema.sql", "V002__row_level_security.sql", "V003__local_identity_and_approval.sql",
          "V004__knowledge_pgvector.sql", "V005__quality_delivery_and_gitlab.sql", "V006__function_search_path_hardening.sql",
          "V007__requirement_attachments.sql", "V008__loopforge_workspace.sql", "V009__reconcile_run_node_projection.sql",
          "V010__workflow_template_catalog.sql")) {
        jdbc.execute(new ClassPathResource("db/migration/" + migration).getContentAsString(StandardCharsets.UTF_8));
      }
      TenantDatabase db = new TenantDatabase(jdbc, new TransactionTemplate(new DataSourceTransactionManager(pg.getPostgresDatabase())));
      ObjectMapper json = new ObjectMapper().findAndRegisterModules();
      RunService runs = new RunService(db, json);
      UUID org = UUID.randomUUID(), user = UUID.randomUUID(), projectId = UUID.randomUUID(), workflowId = UUID.randomUUID(), versionId = UUID.randomUUID(), runId = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_organization(id, code, name, status) VALUES (?, 'RUN', 'Run Test', 'active')", org);
      jdbc.update("INSERT INTO forgecore.fc_user(id, organization_id, username, display_name, email, status) VALUES (?, ?, 'admin', 'Admin', 'admin@test.local', 'active')", user, org);
      jdbc.update("INSERT INTO forgecore.fc_project(id, organization_id, project_key, name, status, default_branch) VALUES (?, ?, 'P1', 'Project', 'active', 'main')", projectId, org);
      jdbc.update("INSERT INTO forgecore.fc_workflow_definition(id, organization_id, project_id, workflow_code, name, category, status, created_by) VALUES (?, ?, ?, 'dummy', 'Dummy', 'custom', 'active', ?)", workflowId, org, projectId, user);
      WorkflowGraph graph = new WorkflowGraph(
          List.of(new WorkflowNode("start", NodeType.START, null, 30, null), new WorkflowNode("a", NodeType.TEST, null, 60, null), new WorkflowNode("b", NodeType.TEST, null, 60, null), new WorkflowNode("end", NodeType.END, null, 30, null)),
          List.of(new WorkflowEdge("start", "a", null), new WorkflowEdge("a", "b", null), new WorkflowEdge("b", "end", null)));
      jdbc.update("INSERT INTO forgecore.fc_workflow_version(id, organization_id, workflow_id, version_no, spec_schema_version, spec_json, checksum, status, published_by, published_at, created_by) VALUES (?, ?, ?, 1, '2.0', ?::jsonb, 'checksum-1', 'published', ?, now(), ?)", versionId, org, workflowId, json.writeValueAsString(graph), user, user);
      jdbc.update("INSERT INTO forgecore.fc_workflow_run(id, organization_id, project_id, workflow_version_id, display_name, status, temporal_workflow_id, current_node_key, spec_snapshot, input_snapshot, started_by) VALUES (?, ?, ?, ?, 'Retry Run', 'blocked', ?, 'b', ?::jsonb, '{}'::jsonb, ?)", runId, org, projectId, versionId, "forgecore-run-" + runId, json.writeValueAsString(graph), user);
      for (String key : List.of("start", "a", "b", "end")) {
        String status = switch (key) { case "start", "a" -> "succeeded"; case "b" -> "failed"; default -> "pending"; };
        jdbc.update("INSERT INTO forgecore.fc_node_execution(id, organization_id, run_id, node_key, node_type, iteration_no, status, output_snapshot, error_code) VALUES (?, ?, ?, ?, ?, 0, ?, ?::jsonb, ?)", UUID.randomUUID(), org, runId, key, key.equals("start") || key.equals("end") ? key : "test", status, status.equals("succeeded") ? "{\"summary\":\"done\"}" : "{}", status.equals("failed") ? "TEST_FAILED" : null);
      }

      var result = runs.retry(org, user, runId, new RunService.RetryRun("a", true));
      assertThat(result.get("status")).isEqualTo("running");
      assertThat(result.get("currentNodeKey")).isEqualTo("a");
      assertThat(jdbc.queryForObject("SELECT status FROM forgecore.fc_node_execution WHERE run_id = ? AND node_key = 'start'", String.class, runId)).isEqualTo("succeeded");
      for (String key : List.of("a", "b", "end")) {
        assertThat(jdbc.queryForObject("SELECT status FROM forgecore.fc_node_execution WHERE run_id = ? AND node_key = ?", String.class, runId, key)).isEqualTo("pending");
        assertThat(jdbc.queryForObject("SELECT output_snapshot::text FROM forgecore.fc_node_execution WHERE run_id = ? AND node_key = ?", String.class, runId, key)).isEqualTo("{}");
      }
      assertThat(jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_outbox_event WHERE organization_id = ? AND aggregate_id = ? AND event_type = 'RunRetry'", Integer.class, org, runId.toString())).isEqualTo(1);
    }
  }
}


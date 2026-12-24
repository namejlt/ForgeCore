package com.forgecore.app.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.app.run.RunScheduleService;
import com.forgecore.app.run.RunService;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class RunScheduleIntegrationTest {
  @Test void claimsDueCronScheduleAndCreatesOutboxDrivenRun() throws Exception {
    try (EmbeddedPostgres pg = EmbeddedPostgres.builder().start()) {
      JdbcTemplate jdbc = new JdbcTemplate(pg.getPostgresDatabase());
      for (String migration : List.of(
          "V001__forgecore_core_schema.sql", "V002__row_level_security.sql", "V003__local_identity_and_approval.sql",
          "V004__knowledge_pgvector.sql", "V005__quality_delivery_and_gitlab.sql", "V006__function_search_path_hardening.sql",
          "V007__requirement_attachments.sql", "V008__loopforge_workspace.sql", "V009__reconcile_run_node_projection.sql",
          "V010__workflow_template_catalog.sql", "V011__run_schedules.sql")) {
        jdbc.execute(new ClassPathResource("db/migration/" + migration).getContentAsString(StandardCharsets.UTF_8));
      }
      TenantDatabase db = new TenantDatabase(jdbc, new TransactionTemplate(new DataSourceTransactionManager(pg.getPostgresDatabase())));
      ObjectMapper json = new ObjectMapper().findAndRegisterModules();
      RunService runs = new RunService(db, json);
      RunScheduleService schedules = new RunScheduleService(db, json, runs);
      UUID org = UUID.randomUUID(), user = UUID.randomUUID(), projectId = UUID.randomUUID(), workflowId = UUID.randomUUID(), versionId = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_organization(id, code, name, status) VALUES (?, 'SCHED', 'Schedule Test', 'active')", org);
      jdbc.update("INSERT INTO forgecore.fc_user(id, organization_id, username, display_name, email, status) VALUES (?, ?, 'admin', 'Admin', 'admin@test.local', 'active')", user, org);
      jdbc.update("INSERT INTO forgecore.fc_project(id, organization_id, project_key, name, status, default_branch) VALUES (?, ?, 'P1', 'Project', 'active', 'main')", projectId, org);
      jdbc.update("INSERT INTO forgecore.fc_workflow_definition(id, organization_id, project_id, workflow_code, name, category, status, created_by) VALUES (?, ?, ?, 'scheduled', 'Scheduled Flow', 'custom', 'active', ?)", workflowId, org, projectId, user);
      jdbc.update("INSERT INTO forgecore.fc_workflow_version(id, organization_id, workflow_id, version_no, spec_schema_version, spec_json, checksum, status, published_by, published_at, created_by) VALUES (?, ?, ?, 1, '2.0', '{\"nodes\":[],\"edges\":[]}'::jsonb, 'scheduled-checksum', 'published', ?, now(), ?)", versionId, org, workflowId, user, user);

      Map<String,Object> schedule = schedules.create(org, user, new RunScheduleService.CreateSchedule(
          projectId, versionId, null, "每日回归", "*/5 * * * *", "Asia/Shanghai", Map.of("prompt", "定时执行"), List.of(), true));
      UUID scheduleId = (UUID) schedule.get("id");
      assertThat(schedule.get("cronExpression")).isEqualTo("0 */5 * * * *");
      assertThat(schedule.get("nextRunAt")).isNotNull();
      assertThat(schedules.list(org, projectId)).hasSize(1);

      jdbc.update("UPDATE forgecore.fc_run_schedule SET next_run_at = now() - interval '1 minute' WHERE id = ?", scheduleId);
      schedules.poll();
      assertThat(jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_workflow_run WHERE organization_id = ? AND project_id = ?", Integer.class, org, projectId)).isEqualTo(1);
      assertThat(jdbc.queryForObject("SELECT last_run_id FROM forgecore.fc_run_schedule WHERE id = ?", UUID.class, scheduleId)).isNotNull();
      assertThat(jdbc.queryForObject("SELECT next_run_at > now() FROM forgecore.fc_run_schedule WHERE id = ?", Boolean.class, scheduleId)).isTrue();
      assertThat(jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_outbox_event WHERE organization_id = ? AND event_type = 'RunCreated'", Integer.class, org)).isEqualTo(1);

      Map<String,Object> disabled = schedules.setEnabled(org, user, scheduleId, false);
      assertThat(disabled.get("enabled")).isEqualTo(false);
      schedules.trigger(org, user, scheduleId);
      assertThat(jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_workflow_run WHERE organization_id = ?", Integer.class, org)).isEqualTo(2);
      schedules.delete(org, user, scheduleId);
      assertThat(jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_run_schedule WHERE organization_id = ?", Integer.class, org)).isZero();
    }
  }
}

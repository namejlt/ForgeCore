package com.forgecore.app.integration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.outbox.OutboxDispatcher;
import com.forgecore.app.outbox.WorkflowStarter;
import com.forgecore.app.persistence.TenantDatabase;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
class OutboxDispatcherIntegrationTest {
 @Test void claimsStringAggregateIdAndStartsQueuedRun() throws Exception {
 try (EmbeddedPostgres pg = EmbeddedPostgres.builder().start()) {
 JdbcTemplate jdbc = new JdbcTemplate(pg.getPostgresDatabase());
 for (String migration : List.of("V001__forgecore_core_schema.sql","V002__row_level_security.sql","V003__local_identity_and_approval.sql","V006__function_search_path_hardening.sql")) jdbc.execute(new ClassPathResource("db/migration/" + migration).getContentAsString(StandardCharsets.UTF_8));
 TenantDatabase db = new TenantDatabase(jdbc, new TransactionTemplate(new DataSourceTransactionManager(pg.getPostgresDatabase())));
 UUID org = UUID.randomUUID(), project = UUID.randomUUID(), workflow = UUID.randomUUID(), version = UUID.randomUUID(), run = UUID.randomUUID(), event = UUID.randomUUID();
 jdbc.update("INSERT INTO forgecore.fc_organization(id, code, name, status) VALUES (?, 'O1', 'Org One', 'active')", org);
 jdbc.update("INSERT INTO forgecore.fc_project(id, organization_id, project_key, name) VALUES (?, ?, 'P1', 'Project One')", project, org);
 jdbc.update("INSERT INTO forgecore.fc_workflow_definition(id, organization_id, project_id, workflow_code, name, category) VALUES (?, ?, ?, 'WF1', 'Workflow One', 'custom')", workflow, org, project);
 jdbc.update("INSERT INTO forgecore.fc_workflow_version(id, organization_id, workflow_id, version_no, spec_json, checksum, status, published_at) VALUES (?, ?, ?, 1, '{}'::jsonb, 'checksum-1', 'published', now())", version, org, workflow);
 jdbc.update("INSERT INTO forgecore.fc_workflow_run(id, organization_id, project_id, workflow_version_id, display_name, status, temporal_workflow_id, spec_snapshot, input_snapshot) VALUES (?, ?, ?, ?, 'Outbox test run', 'queued', ?, '{}'::jsonb, '{\"task\":\"demo\"}'::jsonb)", run, org, project, version, "wf-" + run);
 jdbc.update("INSERT INTO forgecore.fc_outbox_event(id, organization_id, aggregate_type, aggregate_id, event_type, payload) VALUES (?, ?, 'run', ?, 'RunCreated', '{}'::jsonb)", event, org, run.toString());
 AtomicInteger starts = new AtomicInteger();
 UUID[] startedRun = new UUID[1];
 WorkflowStarter starter = new WorkflowStarter() {
 @Override public void startRun(UUID organizationId, UUID runId, UUID workflowVersionId, Map<String,Object> input) { starts.incrementAndGet(); startedRun[0] = runId; }
 @Override public void signalApproval(UUID organizationId, UUID runId, UUID approvalId, String decision, String feedbackTargetNodeKey, String feedback) {}
 @Override public void pause(UUID organizationId, UUID runId) {}
 @Override public void resume(UUID organizationId, UUID runId) {}
 @Override public void cancel(UUID organizationId, UUID runId) {}
 };
 @SuppressWarnings("unchecked") ObjectProvider<WorkflowStarter> providers = mock(ObjectProvider.class);
 when(providers.getIfAvailable()).thenReturn(starter);
 new OutboxDispatcher(db, new ObjectMapper(), providers, 20, 60).poll();
 assertThat(starts).hasValue(1);
 assertThat(startedRun[0]).isEqualTo(run);
 assertThat(jdbc.queryForObject("SELECT status FROM forgecore.fc_outbox_event WHERE id = ?", String.class, event)).isEqualTo("published");
 }
 }
}

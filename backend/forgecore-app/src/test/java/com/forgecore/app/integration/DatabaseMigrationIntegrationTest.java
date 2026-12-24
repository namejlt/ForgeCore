package com.forgecore.app.integration;
import static org.assertj.core.api.Assertions.*;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
class DatabaseMigrationIntegrationTest {
  @Test void appliesPostgresMigrationsAndEnforcesOrganizationRls() throws Exception {
    try (EmbeddedPostgres pg = EmbeddedPostgres.builder().start()) {
      JdbcTemplate admin = new JdbcTemplate(pg.getPostgresDatabase());
      for (String migration : List.of("V001__forgecore_core_schema.sql", "V002__row_level_security.sql", "V003__local_identity_and_approval.sql", "V004__knowledge_pgvector.sql", "V005__quality_delivery_and_gitlab.sql", "V006__function_search_path_hardening.sql", "V007__requirement_attachments.sql", "V008__loopforge_workspace.sql", "V009__reconcile_run_node_projection.sql", "V010__workflow_template_catalog.sql", "V011__run_schedules.sql")) admin.execute(new ClassPathResource("db/migration/" + migration).getContentAsString(StandardCharsets.UTF_8));
      admin.execute("CREATE ROLE forgecore_app LOGIN PASSWORD 'app' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOBYPASSRLS");
      admin.execute("GRANT USAGE ON SCHEMA forgecore TO forgecore_app");
      admin.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA forgecore TO forgecore_app");
      admin.execute("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA forgecore TO forgecore_app");
      admin.execute("GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA forgecore TO forgecore_app");
      UUID org1 = UUID.randomUUID(), org2 = UUID.randomUUID(), user1 = UUID.randomUUID(), user2 = UUID.randomUUID(), project1 = UUID.randomUUID(), project2 = UUID.randomUUID();
      admin.update("INSERT INTO forgecore.fc_organization(id, code, name, status) VALUES (?, 'ORG1', 'Org One', 'active')", org1);
      admin.update("INSERT INTO forgecore.fc_organization(id, code, name, status) VALUES (?, 'ORG2', 'Org Two', 'active')", org2);
      admin.update("INSERT INTO forgecore.fc_user(id, organization_id, username, display_name, email, status) VALUES (?, ?, 'one', 'One', 'one@example.test', 'active')", user1, org1);
      admin.update("INSERT INTO forgecore.fc_user(id, organization_id, username, display_name, email, status) VALUES (?, ?, 'two', 'Two', 'two@example.test', 'active')", user2, org2);
      admin.update("INSERT INTO forgecore.fc_project(id, organization_id, project_key, name, status, default_branch) VALUES (?, ?, 'P1', 'Project One', 'active', 'main')", project1, org1);
      admin.update("INSERT INTO forgecore.fc_project(id, organization_id, project_key, name, status, default_branch) VALUES (?, ?, 'P2', 'Project Two', 'active', 'main')", project2, org2);
      admin.update("INSERT INTO forgecore.fc_gitlab_webhook_event(id, organization_id, gitlab_project_id, event_uuid, event_type, payload) VALUES (?, ?, 1, 'e1', 'Pipeline Hook', '{}'::jsonb)", UUID.randomUUID(), org1);
      admin.update("INSERT INTO forgecore.fc_gitlab_webhook_event(id, organization_id, gitlab_project_id, event_uuid, event_type, payload) VALUES (?, ?, 2, 'e2', 'Pipeline Hook', '{}'::jsonb)", UUID.randomUUID(), org2);
      admin.update("INSERT INTO forgecore.fc_workflow_template(id, organization_id, project_id, template_code, name, category, scope, status) VALUES (?, ?, ?, 'TPL1', 'Template One', 'custom', 'project', 'active')", UUID.randomUUID(), org1, project1);
      admin.update("INSERT INTO forgecore.fc_workflow_template(id, organization_id, project_id, template_code, name, category, scope, status) VALUES (?, ?, ?, 'TPL2', 'Template Two', 'custom', 'project', 'active')", UUID.randomUUID(), org2, project2);      UUID req1 = UUID.randomUUID(), req2 = UUID.randomUUID();
      admin.update("INSERT INTO forgecore.fc_requirement(id, organization_id, project_id, requirement_key, title) VALUES (?, ?, ?, 'R1', 'Req One')", req1, org1, project1);
      admin.update("INSERT INTO forgecore.fc_requirement(id, organization_id, project_id, requirement_key, title) VALUES (?, ?, ?, 'R2', 'Req Two')", req2, org2, project2);
      admin.update("INSERT INTO forgecore.fc_annotation(id, organization_id, project_id, entity_type, entity_id, content) VALUES (?, ?, ?, 'requirement', ?, 'note-one')", UUID.randomUUID(), org1, project1, req1);
      admin.update("INSERT INTO forgecore.fc_annotation(id, organization_id, project_id, entity_type, entity_id, content) VALUES (?, ?, ?, 'requirement', ?, 'note-two')", UUID.randomUUID(), org2, project2, req2);

      admin.update("INSERT INTO forgecore.fc_requirement_attachment(id, organization_id, project_id, requirement_id, filename, content_type, storage_uri, file_size_bytes, checksum) VALUES (?, ?, ?, ?, 'a.txt', 'text/plain', 'fs://a', 1, 'x')", UUID.randomUUID(), org1, project1, req1);
      admin.update("INSERT INTO forgecore.fc_requirement_attachment(id, organization_id, project_id, requirement_id, filename, content_type, storage_uri, file_size_bytes, checksum) VALUES (?, ?, ?, ?, 'b.txt', 'text/plain', 'fs://b', 1, 'y')", UUID.randomUUID(), org2, project2, req2);
      admin.update("INSERT INTO forgecore.fc_code_review(id, organization_id, project_id, reviewer_user_id, status) VALUES (?, ?, ?, ?, 'pending')", UUID.randomUUID(), org1, project1, user1);
      admin.update("INSERT INTO forgecore.fc_code_review(id, organization_id, project_id, reviewer_user_id, status) VALUES (?, ?, ?, ?, 'pending')", UUID.randomUUID(), org2, project2, user2);
      assertThat(admin.queryForObject("SELECT count(*) FROM forgecore.fc_organization_directory", Integer.class)).isEqualTo(2);
      String url = pg.getJdbcUrl("forgecore_app", "postgres");
      try (Connection app = DriverManager.getConnection(url)) {
        assertThat(count(app, "forgecore.fc_user", null)).isZero();
        assertThat(count(app, "forgecore.fc_user", org1)).isEqualTo(1);
        assertThat(count(app, "forgecore.fc_user", org2)).isEqualTo(1);
        assertThat(count(app, "forgecore.fc_gitlab_webhook_event", org1)).isEqualTo(1);
        assertThat(count(app, "forgecore.fc_gitlab_webhook_event", org2)).isEqualTo(1);
        assertThat(count(app, "forgecore.fc_code_review", org1)).isEqualTo(1);
        assertThat(count(app, "forgecore.fc_code_review", org2)).isEqualTo(1);
        assertThat(count(app, "forgecore.fc_requirement_attachment", org1)).isEqualTo(1);
        assertThat(count(app, "forgecore.fc_requirement_attachment", org2)).isEqualTo(1);
        assertThat(count(app, "forgecore.fc_requirement_attachment", null)).isZero();
        assertThat(count(app, "forgecore.fc_workflow_template", org1)).isEqualTo(1);
        assertThat(count(app, "forgecore.fc_workflow_template", org2)).isEqualTo(1);
        assertThat(count(app, "forgecore.fc_workflow_template", null)).isZero();
        assertThat(count(app, "forgecore.fc_annotation", org1)).isEqualTo(1);
        assertThat(count(app, "forgecore.fc_annotation", org2)).isEqualTo(1);
        assertThatThrownBy(() -> insertWebhookAs(app, org1, org2, "cross-tenant")).isInstanceOf(SQLException.class);
      }
    }
  }
  private int count(Connection connection, String table, UUID org) throws Exception { connection.setAutoCommit(false); try { if (org != null) try (PreparedStatement ps = connection.prepareStatement("SELECT set_config('forgecore.org_id', ?, true)")) { ps.setString(1, org.toString()); ps.execute(); } try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery("SELECT count(*) FROM " + table)) { rs.next(); int count = rs.getInt(1); connection.commit(); return count; } } catch (Exception ex) { connection.rollback(); throw ex; } }
  private void insertWebhookAs(Connection connection, UUID currentOrg, UUID rowOrg, String eventUuid) throws Exception { connection.setAutoCommit(false); try (PreparedStatement set = connection.prepareStatement("SELECT set_config('forgecore.org_id', ?, true)")) { set.setString(1, currentOrg.toString()); set.execute(); try (PreparedStatement insert = connection.prepareStatement("INSERT INTO forgecore.fc_gitlab_webhook_event(organization_id, gitlab_project_id, event_uuid, event_type, payload) VALUES (?, 1, ?, 'Pipeline Hook', '{}'::jsonb)")) { insert.setObject(1, rowOrg); insert.setString(2, eventUuid); insert.executeUpdate(); } connection.rollback(); } catch (Exception ex) { connection.rollback(); throw ex; } }
}

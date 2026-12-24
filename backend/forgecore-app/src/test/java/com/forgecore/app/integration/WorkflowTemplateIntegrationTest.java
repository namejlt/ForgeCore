package com.forgecore.app.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.app.workflow.WorkflowService;
import com.forgecore.app.workflow.WorkflowTemplateService;
import com.forgecore.domain.workflow.NodeType;
import com.forgecore.domain.workflow.WorkflowEdge;
import com.forgecore.domain.workflow.WorkflowGraph;
import com.forgecore.domain.workflow.WorkflowNode;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

class WorkflowTemplateIntegrationTest {
  @Test void seedsVersionsPreflightsInstantiatesAndExportsTemplates() throws Exception {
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
      UUID org = UUID.randomUUID(), user = UUID.randomUUID(), projectId = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_organization(id, code, name, status) VALUES (?, 'TPL', 'Template Test', 'active')", org);
      jdbc.update("INSERT INTO forgecore.fc_user(id, organization_id, username, display_name, email, status) VALUES (?, ?, 'admin', 'Admin', 'admin@test.local', 'active')", user, org);
      jdbc.update("INSERT INTO forgecore.fc_project(id, organization_id, project_key, name, status, default_branch) VALUES (?, ?, 'T1', 'Template Project', 'active', 'main')", projectId, org);

      WorkflowTemplateService templates = new WorkflowTemplateService(db, json);
      WorkflowService workflows = new WorkflowService(db, json, templates);

      List<Map<String,Object>> catalog = templates.list(org, projectId);
      assertThat(catalog).extracting(item -> item.get("templateCode")).contains("SOP-01", "SOP-02", "SOP-03", "SOP-04", "LOCAL-01");
      assertThat(catalog).allMatch(item -> item.get("versionId") != null && ((Number) item.get("versionNo")).intValue() >= 1);

      WorkflowTemplateService.ResolvedTemplate local = templates.resolvePublished(org, null, "LOCAL-01");
      Map<String,Object> preflight = templates.preflight(org, local.versionId(), projectId, "codex", null);
      assertThat(preflight.get("ready")).isEqualTo(true);
      assertThat((List<?>) preflight.get("warnings")).isNotEmpty();

      Map<String,Object> instantiated = workflows.instantiateTemplate(org, user,
          new WorkflowService.InstantiateTemplate(projectId, "LOCAL-01", "template_local_run", "模板本地交付", "codex", null));
      UUID workflowId = (UUID) ((Map<?,?>) instantiated.get("workflow")).get("id");
      UUID workflowVersionId = (UUID) ((Map<?,?>) instantiated.get("version")).get("id");
      assertThat(instantiated.get("templateVersionId")).isEqualTo(local.versionId());
      assertThat(jdbc.queryForObject("SELECT status FROM forgecore.fc_workflow_version WHERE id = ?", String.class, workflowVersionId)).isEqualTo("published");
      assertThat(jdbc.queryForObject("SELECT count(*) FROM forgecore.fc_agent_version WHERE organization_id = ?", Integer.class, org)).isGreaterThanOrEqualTo(2);

      Map<String,Object> exported = templates.exportVersion(org, local.versionId());
      assertThat(exported.get("templateCode")).isEqualTo("LOCAL-01");
      assertThat(exported.get("bundle")).isNotNull();

      Map<String,Object> imported = templates.importTemplate(org, user,
          new WorkflowTemplateService.ImportTemplateRequest("LOCAL-IMPORT", "导入的本地交付", "product_delivery", "导入验证", "organization", null, local.bundle(), true));
      assertThat(imported.get("templateId")).isNotNull();
      assertThat(templates.list(org, projectId)).extracting(item -> item.get("templateCode")).contains("LOCAL-IMPORT");

      Map<String,Object> saved = templates.saveWorkflowAsTemplate(org, user, workflowId, workflowVersionId,
          new WorkflowTemplateService.SaveAsTemplateRequest("SAVED-LOCAL", "已保存流程模板", "product_delivery", "从流程版本保存", true));
      assertThat(saved.get("templateId")).isNotNull();

      WorkflowGraph unsupported = new WorkflowGraph(List.of(
          new WorkflowNode("start", NodeType.START, null, 30, null),
          new WorkflowNode("parallel", NodeType.PARALLEL, null, 30, null),
          new WorkflowNode("end", NodeType.END, null, 30, null)),
          List.of(new WorkflowEdge("start", "parallel", null), new WorkflowEdge("parallel", "end", null)));
      Map<String,Object> invalid = templates.create(org, user, new WorkflowTemplateService.CreateTemplateRequest(
          projectId, "BAD-PARALLEL", "未实现节点", "custom", "应在发布时拒绝", "project",
          new WorkflowTemplateService.TemplateBundle(unsupported, List.of(), List.of(), Map.of(), Map.of())));
      UUID invalidVersionId = (UUID) ((Map<?,?>) ((List<?>) invalid.get("versions")).getFirst()).get("id");
      assertThatThrownBy(() -> templates.publishVersion(org, user, invalidVersionId)).hasMessageContaining("UNSUPPORTED_NODE_TYPE");
    }
  }
}

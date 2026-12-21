package com.forgecore.domain.artifact;
import java.util.*;
public final class ArtifactSchemaValidator {
  private ArtifactSchemaValidator() {}
  public static List<String> validate(ArtifactType type, String contentType, Map<String,Object> metadata) {
    List<String> errors = new ArrayList<>(); Map<String,Object> m = metadata == null ? Map.of() : metadata;
    switch (type) {
      case REQUIREMENT_PRD -> { if (!m.containsKey("prdJson") && !m.containsKey("prdMarkdown")) errors.add("requirement_prd requires prdJson or prdMarkdown metadata"); }
      case PRODUCT_PAGE_SPEC -> require(m, errors, "pageId", "pageName", "route", "userRoles", "components", "actions", "dataFields", "validation", "states", "permissions", "acceptance");
      case PROTOTYPE_HTML -> { if (!"text/html".equalsIgnoreCase(contentType) && !String.valueOf(contentType).contains("html")) errors.add("prototype_html requires text/html content"); if (!m.containsKey("entryFile")) errors.add("prototype_html requires entryFile"); }
      case UI_DESIGN_SYSTEM -> require(m, errors, "tokens", "components", "accessibility");
      case UI_PAGE_IMPL -> { require(m, errors, "pageId"); if (!m.containsKey("previewUrl") && !m.containsKey("entryFile")) errors.add("ui_page_impl requires previewUrl or entryFile"); }
      case ARCHITECTURE_MD -> { if (!m.containsKey("modules")) errors.add("architecture_md requires modules"); }
      case DATABASE_SCHEMA_SQL -> require(m, errors, "migrationId", "dialect");
      case OPENAPI_YAML -> require(m, errors, "openapiVersion");
      case ERD_MERMAID -> require(m, errors, "schemaVersion");
      case DEVELOPMENT_TASKS -> { Object tasks = m.get("tasks"); if (!(tasks instanceof Collection<?> c) || c.isEmpty()) errors.add("development_tasks requires a non-empty tasks list"); }
      case TEST_REPORT -> require(m, errors, "status", "summary");
      case DELIVERY_REPORT -> require(m, errors, "version", "summary");
    }
    return List.copyOf(errors);
  }
  private static void require(Map<String,Object> metadata, List<String> errors, String... fields) { for (String field : fields) { Object value = metadata.get(field); if (value == null || (value instanceof String s && s.isBlank()) || (value instanceof Collection<?> c && c.isEmpty())) errors.add(field + " is required"); } }
}

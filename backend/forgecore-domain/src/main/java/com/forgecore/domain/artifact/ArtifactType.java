package com.forgecore.domain.artifact;
public enum ArtifactType {
  REQUIREMENT_PRD, PRODUCT_PAGE_SPEC, PROTOTYPE_HTML, UI_DESIGN_SYSTEM, UI_PAGE_IMPL,
  ARCHITECTURE_MD, DATABASE_SCHEMA_SQL, OPENAPI_YAML, ERD_MERMAID, DEVELOPMENT_TASKS,
  TEST_REPORT, DELIVERY_REPORT;
  public String apiValue() { return name().toLowerCase(); }
  public static ArtifactType from(String value) { return valueOf(value.trim().toUpperCase().replace('-', '_')); }
}

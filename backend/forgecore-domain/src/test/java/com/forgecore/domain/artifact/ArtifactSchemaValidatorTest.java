package com.forgecore.domain.artifact;
import static org.assertj.core.api.Assertions.assertThat;
import java.util.*;
import org.junit.jupiter.api.Test;
class ArtifactSchemaValidatorTest {
  @Test void productPageRequiresAllSpecFields() {
    assertThat(ArtifactSchemaValidator.validate(ArtifactType.PRODUCT_PAGE_SPEC, "application/json", Map.of("pageId", "p1", "pageName", "List"))).contains("route is required", "components is required");
  }
  @Test void validUiDesignAndOpenApiPass() {
    assertThat(ArtifactSchemaValidator.validate(ArtifactType.UI_DESIGN_SYSTEM, "application/json", Map.of("tokens", List.of("color"), "components", List.of("button"), "accessibility", Map.of("keyboard", true)))).isEmpty();
    assertThat(ArtifactSchemaValidator.validate(ArtifactType.OPENAPI_YAML, "application/yaml", Map.of("openapiVersion", "3.1.0"))).isEmpty();
  }
  @Test void prototypeMustBeHtmlWithEntryFile() {
    assertThat(ArtifactSchemaValidator.validate(ArtifactType.PROTOTYPE_HTML, "image/png", Map.of())).contains("prototype_html requires text/html content", "prototype_html requires entryFile");
  }
}

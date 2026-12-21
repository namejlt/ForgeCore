package com.forgecore.domain.artifact;
import static org.assertj.core.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
class JsonSchemaValidatorTest {
  @Test void validatesRequiredTypesAndNestedItems() {
    Map<String,Object> schema = Map.of("type","object","required",List.of("title","items"),"properties",Map.of("title",Map.of("type","string","minLength",2),"items",Map.of("type","array","items",Map.of("type","object","required",List.of("id"),"properties",Map.of("id",Map.of("type","string"))))));
    assertThat(JsonSchemaValidator.validate(schema, Map.of("title","PRD","items",List.of(Map.of("id","1"))))).isEmpty();
    assertThat(JsonSchemaValidator.validate(schema, Map.of("title","x","items",List.of(Map.of())))).hasSize(2);
  }
}

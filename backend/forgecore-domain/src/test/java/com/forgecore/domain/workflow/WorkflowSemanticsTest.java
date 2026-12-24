package com.forgecore.domain.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WorkflowSemanticsTest {
  @Test void matchesTypedAndNestedConditionsConsistently() {
    Map<String, Object> output = new LinkedHashMap<>();
    output.put("decision", "approved");
    output.put("retryCount", 2);
    output.put("nested", Map.of("ok", true, "label", "READY"));

    assertThat(WorkflowSemantics.matches("decision == \"approved\"", output)).isTrue();
    assertThat(WorkflowSemantics.matches("decision != 'rejected'", output)).isTrue();
    assertThat(WorkflowSemantics.matches("retryCount == 2", output)).isTrue();
    assertThat(WorkflowSemantics.matches("nested.ok == true", output)).isTrue();
    assertThat(WorkflowSemantics.matches("nested.label == \"ready\"", output)).isTrue();
    assertThat(WorkflowSemantics.matches("nested.missing == null", output)).isTrue();
    assertThat(WorkflowSemantics.matches("nested.ok", output)).isTrue();
  }

  @Test void appliesTheSameJoinRuleToLocalAndTemporalInputs() {
    Map<String, Map<String, Object>> outputs = Map.of("a", Map.of("route", "A"));
    List<WorkflowEdge> incoming = List.of(
        new WorkflowEdge("a", "join", "route == A"),
        new WorkflowEdge("b", "join", "route == B"));

    assertThat(WorkflowSemantics.shouldExecute(
        incoming, outputs, null, WorkflowSemantics.JOIN_ALL_SUCCESS)).isTrue();
    assertThat(WorkflowSemantics.shouldExecute(
        incoming, outputs, null, WorkflowSemantics.JOIN_NONE_FAILED_MIN_ONE_SUCCESS)).isTrue();
    assertThat(WorkflowSemantics.shouldExecute(
        incoming, outputs, Set.of("a"), WorkflowSemantics.JOIN_NONE_FAILED_MIN_ONE_SUCCESS)).isFalse();
    assertThat(WorkflowSemantics.shouldExecute(incoming, Map.of("a", Map.of("route", "A"), "b", Map.of("route", "B")), null, WorkflowSemantics.JOIN_NONE_FAILED_MIN_ONE_SUCCESS)).isTrue();
    assertThat(WorkflowSemantics.shouldExecute(incoming, Map.of("a", Map.of("route", "A"), "b", Map.of("route", "X")), null, WorkflowSemantics.JOIN_ALL_SUCCESS)).isFalse();
  }
}



package com.forgecore.domain.task;
import static org.assertj.core.api.Assertions.assertThat;
import java.util.*;
import org.junit.jupiter.api.Test;
class TaskDagValidatorTest {
  @Test void acceptsValidParallelDag() {
    var report = TaskDagValidator.validate(List.of(new DevelopmentTaskNode("backend", List.of(), null), new DevelopmentTaskNode("frontend", List.of(), null), new DevelopmentTaskNode("integration", List.of("backend", "frontend"), null)));
    assertThat(report.valid()).isTrue();
  }
  @Test void rejectsCyclesUnknownDependenciesAndDuplicates() {
    var report = TaskDagValidator.validate(List.of(new DevelopmentTaskNode("a", List.of("b"), null), new DevelopmentTaskNode("b", List.of("a"), null), new DevelopmentTaskNode("c", List.of("missing"), null), new DevelopmentTaskNode("a", List.of(), null)));
    assertThat(report.valid()).isFalse(); assertThat(report.errors()).anyMatch(e -> e.contains("Duplicate")); assertThat(report.errors()).anyMatch(e -> e.contains("Unknown dependency")); assertThat(report.errors()).anyMatch(e -> e.contains("cycle"));
  }
}

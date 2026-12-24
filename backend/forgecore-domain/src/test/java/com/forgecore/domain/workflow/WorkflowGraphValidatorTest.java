package com.forgecore.domain.workflow;
import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
class WorkflowGraphValidatorTest {
  @Test void validDagPasses() {
    var graph = new WorkflowGraph(List.of(new WorkflowNode("start", NodeType.START, null, null, null), new WorkflowNode("code", NodeType.AGENT, UUID.randomUUID(), 300, 1000L), new WorkflowNode("end", NodeType.END, null, null, null)), List.of(new WorkflowEdge("start", "code", null), new WorkflowEdge("code", "end", null)));
    var report = WorkflowGraphValidator.validate(graph);
    assertThat(report.valid()).isTrue();
  }
  @Test void rejectsUnreachableCycleAndUnboundAgent() {
    var graph = new WorkflowGraph(List.of(new WorkflowNode("start", NodeType.START, null, null, null), new WorkflowNode("a", NodeType.AGENT, null, 0, -1L), new WorkflowNode("b", NodeType.TEST, null, null, null), new WorkflowNode("end", NodeType.END, null, null, null)), List.of(new WorkflowEdge("a", "b", null), new WorkflowEdge("b", "a", null)));
    var report = WorkflowGraphValidator.validate(graph);
    assertThat(report.valid()).isFalse();
    assertThat(report.errors()).extracting(ValidationIssue::code).contains("CYCLE_DETECTED", "AGENT_VERSION_REQUIRED", "UNREACHABLE_NODE", "NO_PATH_TO_END");
  }
  @Test void warnsWhenConditionalJoinUsesAllSuccess() {
    var graph = new WorkflowGraph(List.of(new WorkflowNode("start", NodeType.START, null, null, null), new WorkflowNode("left", NodeType.TEST, null, null, null), new WorkflowNode("join", NodeType.TEST, null, null, null), new WorkflowNode("end", NodeType.END, null, null, null)), List.of(new WorkflowEdge("start", "left", null), new WorkflowEdge("left", "join", "decision == \"approved\""), new WorkflowEdge("start", "join", "decision == \"rejected\""), new WorkflowEdge("join", "end", null)));
    var report = WorkflowGraphValidator.validate(graph);
    assertThat(report.valid()).isTrue();
    assertThat(report.warnings()).extracting(ValidationIssue::code).contains("CONDITIONAL_JOIN_ALL_SUCCESS");
  }
  @Test void rejectsInvalidRetryAndJoinConfiguration() {
    var graph = new WorkflowGraph(List.of(new WorkflowNode("start", NodeType.START, null, null, null), new WorkflowNode("join", NodeType.TEST, null, null, null, java.util.Map.of("maxAttempts", 12, "joinRule", "any")), new WorkflowNode("end", NodeType.END, null, null, null)), List.of(new WorkflowEdge("start", "join", null), new WorkflowEdge("join", "end", null)));
    var report = WorkflowGraphValidator.validate(graph);
    assertThat(report.valid()).isFalse();
    assertThat(report.errors()).extracting(ValidationIssue::code).contains("INVALID_MAX_ATTEMPTS", "INVALID_JOIN_RULE");
  }
  @Test void rejectsNodeTypesThatTheRuntimeDoesNotImplement() {
    var graph = new WorkflowGraph(List.of(new WorkflowNode("start", NodeType.START, null, null, null), new WorkflowNode("parallel", NodeType.PARALLEL, null, null, null), new WorkflowNode("end", NodeType.END, null, null, null)), List.of(new WorkflowEdge("start", "parallel", null), new WorkflowEdge("parallel", "end", null)));
    var report = WorkflowGraphValidator.validate(graph);
    assertThat(report.valid()).isFalse();
    assertThat(report.errors()).extracting(ValidationIssue::code).contains("UNSUPPORTED_NODE_TYPE");
  }}

package com.forgecore.domain.workflow;
import java.util.List;
public record ValidationReport(boolean valid, List<ValidationIssue> errors, List<ValidationIssue> warnings) {
  public static ValidationReport of(List<ValidationIssue> issues) {
    var errors = issues.stream().filter(i -> i.severity() == ValidationIssue.Severity.ERROR).toList();
    var warnings = issues.stream().filter(i -> i.severity() == ValidationIssue.Severity.WARNING).toList();
    return new ValidationReport(errors.isEmpty(), errors, warnings);
  }
}

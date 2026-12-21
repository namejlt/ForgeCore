package com.forgecore.domain.workflow;
public record ValidationIssue(String code, String message, Severity severity) {
  public enum Severity { ERROR, WARNING }
}

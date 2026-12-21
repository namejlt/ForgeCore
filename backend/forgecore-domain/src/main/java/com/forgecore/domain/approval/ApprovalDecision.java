package com.forgecore.domain.approval;
import java.util.Locale;
public enum ApprovalDecision {
  APPROVE, APPROVE_WITH_CHANGES, REQUEST_CHANGES, PROVIDE_INFORMATION, ESCALATE, REJECT, CANCEL;
  public String apiValue() { return name().toLowerCase(Locale.ROOT); }
  public static ApprovalDecision fromApi(String value) {
    return valueOf(value.trim().toUpperCase(Locale.ROOT));
  }
}

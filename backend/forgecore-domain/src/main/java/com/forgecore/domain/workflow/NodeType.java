package com.forgecore.domain.workflow;
import java.util.Locale;
public enum NodeType { START, END, AGENT, HUMAN_GATE, QUALITY_GATE, SCRIPT, GIT, BUILD, TEST, DEPLOY, CONDITION, PARALLEL, JOIN, LOOP, SUBFLOW;
  public static NodeType from(String value) { return valueOf(value.trim().toUpperCase(Locale.ROOT)); }
}

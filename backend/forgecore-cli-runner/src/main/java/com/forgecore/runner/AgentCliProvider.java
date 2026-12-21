package com.forgecore.runner;
import java.util.List;
public interface AgentCliProvider {
  String kind();
  CliDetection detect(String binary);
  PreparedCommand prepare(CliInvocation invocation);
  List<CliEvent> parse(String line);
}

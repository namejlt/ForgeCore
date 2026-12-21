package com.forgecore.runner;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
public record PreparedCommand(List<String> argv, Map<String, String> environment, Path workingDirectory, Path privateHome) {
  public PreparedCommand { argv = List.copyOf(argv); environment = Map.copyOf(environment); }
}

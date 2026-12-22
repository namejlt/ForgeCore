package com.forgecore.runner;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
public record PreparedCommand(List<String> argv, Map<String, String> environment, Path workingDirectory, Path privateHome, String stdin) {
 public PreparedCommand(List<String> argv, Map<String, String> environment, Path workingDirectory, Path privateHome) { this(argv, environment, workingDirectory, privateHome, null); }
 public PreparedCommand { argv = List.copyOf(argv); environment = Map.copyOf(environment); }
}

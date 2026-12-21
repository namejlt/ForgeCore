package com.forgecore.runner;
import java.util.List;
import java.util.Map;
public record RunnerResult(int exitCode, boolean timedOut, String sessionId, String summary,
    List<String> changedFiles, Map<String, Object> usage, String stderr) {}

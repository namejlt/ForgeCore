package com.forgecore.runner;
public record ProcessResult(int exitCode, boolean timedOut, String stderr, long durationMs) {}

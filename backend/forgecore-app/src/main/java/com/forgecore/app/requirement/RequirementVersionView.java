package com.forgecore.app.requirement;
import java.time.Instant;
import java.util.*;
public record RequirementVersionView(UUID id, int versionNo, Map<String,Object> rawInput, String prdMarkdown, Map<String,Object> prdJson, List<Object> userStories, List<Object> acceptanceCriteria, List<Object> openQuestions, Map<String,Object> qualitySummary, String checksum, Instant createdAt) {}

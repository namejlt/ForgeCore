package com.forgecore.app.task;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
public record DevelopmentTaskView(UUID id, UUID projectId, UUID requirementId, UUID runId, String taskKey, String title, String description, String taskType, String status, String priority, List<String> dependencies, List<Object> inputArtifacts, List<Object> outputArtifacts, List<Object> acceptanceCriteria, UUID assignedAgentId, UUID repositoryId, String targetBranch, Instant createdAt, Instant updatedAt) {}

package com.forgecore.app.project;

import java.time.Instant;
import java.util.UUID;

public record RepositoryView(
    UUID id,
    UUID projectId,
    String provider,
    String gitlabInstanceUrl,
    long gitlabProjectId,
    String projectPath,
    String cloneUrl,
    String webUrl,
    String defaultBranch,
    String repositoryRole,
    boolean primary,
    String status,
    String localPath,
    Instant createdAt
) {}

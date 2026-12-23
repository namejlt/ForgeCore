package com.forgecore.app.artifact;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
public record ArtifactView(UUID id, UUID projectId, UUID requirementId, UUID runId, String artifactKey,
    String artifactType, String name, int versionNo, String contentType, long fileSizeBytes,
    String checksum, Map<String,Object> metadata, String sourceNodeKey, String downloadUrl, Instant createdAt) {}

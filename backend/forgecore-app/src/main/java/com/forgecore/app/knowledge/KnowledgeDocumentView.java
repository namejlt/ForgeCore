package com.forgecore.app.knowledge;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
public record KnowledgeDocumentView(UUID id, UUID projectId, String title, String sourceType, String sourceUri, Integer versionNo, String indexingStatus, Map<String,Object> accessScope, Instant validUntil, Instant createdAt) {}

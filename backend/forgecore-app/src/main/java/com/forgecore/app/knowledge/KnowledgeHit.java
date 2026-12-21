package com.forgecore.app.knowledge;
import java.util.UUID;
public record KnowledgeHit(UUID documentId, UUID chunkId, int chunkNo, String title, String content, String sourceUri, Integer documentVersion, double score) {}

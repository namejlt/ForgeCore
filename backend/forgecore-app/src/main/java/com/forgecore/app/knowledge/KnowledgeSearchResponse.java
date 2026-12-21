package com.forgecore.app.knowledge;
import java.util.List;
public record KnowledgeSearchResponse(String query, List<KnowledgeHit> hits) {}

package com.forgecore.app.requirement;
import java.util.UUID;
public record AnalysisAccepted(UUID requirementId, UUID runId, UUID workflowVersionId, String status) {}

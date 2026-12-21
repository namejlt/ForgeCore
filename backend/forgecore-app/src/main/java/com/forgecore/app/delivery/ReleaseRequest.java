package com.forgecore.app.delivery;
import java.util.UUID;
public record ReleaseRequest(UUID deploymentId, UUID deliveryId, UUID projectId, UUID environmentId, String environmentType, String externalEndpoint, String secretRef, String version, UUID rollbackOf, String requestedByUserId) {}

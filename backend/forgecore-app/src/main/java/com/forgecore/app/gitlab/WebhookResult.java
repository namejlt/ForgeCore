package com.forgecore.app.gitlab;
public record WebhookResult(boolean accepted, boolean duplicate, String eventUuid, String eventType) {}

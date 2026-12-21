package com.forgecore.app.gitlab;
public record GitLabPipeline(long id, String webUrl, String status, String sha, String ref) {}

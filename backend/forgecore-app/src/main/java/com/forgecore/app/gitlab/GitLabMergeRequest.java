package com.forgecore.app.gitlab;
public record GitLabMergeRequest(long iid, String webUrl, String state, String sourceBranch, String targetBranch, String sha, String detailedMergeStatus) {}

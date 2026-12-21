package com.forgecore.app.gitlab;
import java.util.Map;
public interface GitLabPort {
  default boolean checkProject(String instanceUrl, long gitlabProjectId, String secretRef) { return true; }
  GitLabMergeRequest createMergeRequest(String instanceUrl, long gitlabProjectId, String secretRef, String sourceBranch, String targetBranch, String title, String description);
  GitLabMergeRequest getMergeRequest(String instanceUrl, long gitlabProjectId, String secretRef, long mergeRequestIid);
  GitLabPipeline triggerPipeline(String instanceUrl, long gitlabProjectId, String secretRef, String ref, Map<String,String> variables);
  GitLabPipeline getPipeline(String instanceUrl, long gitlabProjectId, String secretRef, long pipelineId);
}

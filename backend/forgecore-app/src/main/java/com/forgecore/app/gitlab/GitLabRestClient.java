package com.forgecore.app.gitlab;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.secret.SecretResolver;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.stereotype.Component;
@Component
public class GitLabRestClient implements GitLabPort {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {}; private final ObjectMapper json; private final SecretResolver secrets; private final HttpClient client;
  public GitLabRestClient(ObjectMapper json, SecretResolver secrets) { this.json = json; this.secrets = secrets; this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(); }
  @Override public boolean checkProject(String instanceUrl, long gitlabProjectId, String secretRef) { return send(instanceUrl, gitlabProjectId, secretRef, "GET", "", null) != null; }
  @Override public GitLabMergeRequest createMergeRequest(String instanceUrl, long projectId, String secretRef, String source, String target, String title, String description) { Map<String,Object> body = new LinkedHashMap<>(); body.put("source_branch", source); body.put("target_branch", target); body.put("title", title); body.put("description", description == null ? "" : description); body.put("remove_source_branch", false); return mergeRequest(send(instanceUrl, projectId, secretRef, "POST", "/merge_requests", body)); }
  @Override public GitLabMergeRequest getMergeRequest(String instanceUrl, long projectId, String secretRef, long iid) { return mergeRequest(send(instanceUrl, projectId, secretRef, "GET", "/merge_requests/" + iid, null)); }
  @Override public GitLabPipeline triggerPipeline(String instanceUrl, long projectId, String secretRef, String ref, Map<String,String> variables) { Map<String,Object> body = new LinkedHashMap<>(); body.put("ref", ref); List<Map<String,String>> vars = new ArrayList<>(); variables.forEach((k,v) -> vars.add(Map.of("key", k, "value", v))); body.put("variables", vars); return pipeline(send(instanceUrl, projectId, secretRef, "POST", "/pipeline", body)); }
  @Override public GitLabPipeline getPipeline(String instanceUrl, long projectId, String secretRef, long pipelineId) { return pipeline(send(instanceUrl, projectId, secretRef, "GET", "/pipelines/" + pipelineId, null)); }
  private Map<String,Object> send(String instanceUrl, long projectId, String secretRef, String method, String suffix, Object body) {
    try { String token = secrets.resolve(secretRef); String base = instanceUrl.endsWith("/") ? instanceUrl.substring(0, instanceUrl.length() - 1) : instanceUrl; URI uri = URI.create(base + "/api/v4/projects/" + projectId + suffix); HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).header("PRIVATE-TOKEN", token).header("Accept", "application/json").header("Content-Type", "application/json"); if ("GET".equals(method)) builder.GET(); else builder.POST(body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))); HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString()); if (response.statusCode() < 200 || response.statusCode() >= 300) throw new GitLabException("GitLab API returned HTTP " + response.statusCode()); return json.readValue(response.body(), MAP); } catch (GitLabException ex) { throw ex; } catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new GitLabException("GitLab request interrupted", ex); } catch (Exception ex) { throw new GitLabException("GitLab request failed", ex); }
  }
  private GitLabMergeRequest mergeRequest(Map<String,Object> m) { return new GitLabMergeRequest(number(m.get("iid")), str(m.get("web_url")), str(m.get("state")), str(m.get("source_branch")), str(m.get("target_branch")), str(m.get("sha")), str(m.get("detailed_merge_status"))); }
  private GitLabPipeline pipeline(Map<String,Object> m) { return new GitLabPipeline(number(m.get("id")), str(m.get("web_url")), str(m.get("status")), str(m.get("sha")), str(m.get("ref"))); }
  private static long number(Object value) { return value instanceof Number n ? n.longValue() : 0L; }
  private static String str(Object value) { return value == null ? null : String.valueOf(value); }
}

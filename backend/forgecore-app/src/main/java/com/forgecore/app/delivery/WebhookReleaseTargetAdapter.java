package com.forgecore.app.delivery;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.secret.SecretResolver;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
@Component @ConditionalOnProperty(name="forgecore.integrations.release.enabled", havingValue="true")
public class WebhookReleaseTargetAdapter implements ReleaseTargetAdapter {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {}; private final ObjectMapper json; private final SecretResolver secrets; private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  public WebhookReleaseTargetAdapter(ObjectMapper json, SecretResolver secrets) { this.json = json; this.secrets = secrets; }
  @Override public ReleaseReceipt request(ReleaseRequest request) { return send(request, false); }
  @Override public ReleaseReceipt rollback(ReleaseRequest request) { return send(request, true); }
  private ReleaseReceipt send(ReleaseRequest req, boolean rollback) { try { String endpoint = rollback ? req.externalEndpoint() + "/rollback" : req.externalEndpoint(); Map<String,Object> body = new LinkedHashMap<>(); body.put("deploymentId", req.deploymentId()); body.put("deliveryId", req.deliveryId()); body.put("projectId", req.projectId()); body.put("environmentId", req.environmentId()); body.put("environmentType", req.environmentType()); body.put("version", req.version()); body.put("rollbackOf", req.rollbackOf()); body.put("requestedBy", req.requestedByUserId()); HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(endpoint)).timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json").header("Accept", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))); if (req.secretRef() != null && !req.secretRef().isBlank()) builder.header("Authorization", "Bearer " + secrets.resolve(req.secretRef())); HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString()); if (response.statusCode() < 200 || response.statusCode() >= 300) throw new IllegalStateException("Release system returned HTTP " + response.statusCode()); Map<String,Object> parsed = response.body().isBlank() ? Map.of() : json.readValue(response.body(), MAP); return new ReleaseReceipt(str(parsed.get("externalId"), req.deploymentId().toString()), str(parsed.getOrDefault("status", rollback ? "rolled_back" : "requested"), rollback ? "rolled_back" : "requested"), str(parsed.get("externalUrl"), null), str(parsed.get("message"), null)); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException("Release system request interrupted", ex); } catch (Exception ex) { throw new IllegalStateException("Release system request failed", ex); } }
  private static String str(Object value, String fallback) { return value == null ? fallback : String.valueOf(value); }
}

package com.forgecore.app.executor;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.security.cert.*;
import java.time.Duration;
import java.util.*;
import javax.net.ssl.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
@Component @ConditionalOnProperty(name="forgecore.executor.mode", havingValue="k8s")
public class InClusterKubernetesJobClient implements KubernetesJobClient {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {}; private final ObjectMapper json; private final HttpClient client; private final String apiServer; private final Path tokenFile;
  public InClusterKubernetesJobClient(ObjectMapper json, @Value("${forgecore.executor.k8s.api-server:https://kubernetes.default.svc}") String apiServer, @Value("${forgecore.executor.k8s.token-file:/var/run/secrets/kubernetes.io/serviceaccount/token}") String tokenFile, @Value("${forgecore.executor.k8s.ca-file:/var/run/secrets/kubernetes.io/serviceaccount/ca.crt}") String caFile) { this.json = json; this.apiServer = apiServer.endsWith("/") ? apiServer.substring(0, apiServer.length() - 1) : apiServer; this.tokenFile = Path.of(tokenFile); HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)); Path ca = Path.of(caFile); if (Files.isRegularFile(ca)) { try { SSLContext ssl = sslContext(ca); builder.sslContext(ssl); } catch (Exception ex) { throw new IllegalStateException("Cannot configure Kubernetes CA", ex); } } this.client = builder.build(); }
  @Override public void createJob(Map<String,Object> manifest) { send("POST", "/apis/batch/v1/namespaces/" + encode(namespaceOf(manifest)) + "/jobs", manifest); }
  @Override public JobStatus status(String namespace, String jobName) { Map<String,Object> job = send("GET", "/apis/batch/v1/namespaces/" + encode(namespace) + "/jobs/" + encode(jobName), null); Map<String,Object> status = map(job.get("status")); long succeeded = number(status.get("succeeded")), failed = number(status.get("failed")); String reason = failed > 0 ? "JobFailed" : succeeded > 0 ? "Completed" : "Running"; return new JobStatus(succeeded > 0, failed > 0, reason); }
  @Override public String podLogs(String namespace, String jobName) { Map<String,Object> pods = send("GET", "/api/v1/namespaces/" + encode(namespace) + "/pods?labelSelector=" + encode("job-name=" + jobName), null); List<Map<String,Object>> items = list(pods.get("items")); if (items.isEmpty()) return ""; Map<String,Object> pod = items.getFirst(); String podName = String.valueOf(map(pod.get("metadata")).get("name")); return sendText("GET", "/api/v1/namespaces/" + encode(namespace) + "/pods/" + encode(podName) + "/log", null); }
  @Override public void deleteJob(String namespace, String jobName) { try { sendText("DELETE", "/apis/batch/v1/namespaces/" + encode(namespace) + "/jobs/" + encode(jobName) + "?propagationPolicy=Background", null); } catch (RuntimeException ignored) {} }
  private Map<String,Object> send(String method, String path, Object body) { String text = sendText(method, path, body); try { return text.isBlank() ? Map.of() : json.readValue(text, MAP); } catch (Exception ex) { throw new IllegalStateException("Invalid Kubernetes API response", ex); } }
  private String sendText(String method, String path, Object body) { try { String token = Files.readString(tokenFile).trim(); HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(apiServer + path)).timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + token).header("Accept", "application/json").header("Content-Type", "application/json"); if ("GET".equals(method)) builder.GET(); else { String content = body == null ? "" : json.writeValueAsString(body); builder.method(method, HttpRequest.BodyPublishers.ofString(content)); } HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString()); if (response.statusCode() < 200 || response.statusCode() >= 300) throw new IllegalStateException("Kubernetes API returned HTTP " + response.statusCode()); return response.body(); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException("Kubernetes API interrupted", ex); } catch (Exception ex) { throw new IllegalStateException("Kubernetes API request failed", ex); } }
  private static String namespaceOf(Map<String,Object> manifest) { return String.valueOf(map(manifest.get("metadata")).getOrDefault("namespace", "default")); }
  private static SSLContext sslContext(Path caFile) throws Exception { CertificateFactory factory = CertificateFactory.getInstance("X.509"); Certificate certificate; try (InputStream in = Files.newInputStream(caFile)) { certificate = factory.generateCertificate(in); } KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType()); store.load(null, null); store.setCertificateEntry("kubernetes-ca", certificate); TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); tmf.init(store); SSLContext context = SSLContext.getInstance("TLS"); context.init(null, tmf.getTrustManagers(), null); return context; }
  @SuppressWarnings("unchecked") private static Map<String,Object> map(Object value) { return value instanceof Map<?,?> m ? (Map<String,Object>) m : Map.of(); }
  @SuppressWarnings("unchecked") private static List<Map<String,Object>> list(Object value) { return value instanceof List<?> l ? (List<Map<String,Object>>) l : List.of(); }
  private static long number(Object value) { return value instanceof Number n ? n.longValue() : 0L; }
  private static String encode(String value) { return URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8); }
}

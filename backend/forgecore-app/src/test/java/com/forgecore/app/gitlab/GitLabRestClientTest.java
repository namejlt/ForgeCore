package com.forgecore.app.gitlab;
import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.secret.SecretResolver;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
class GitLabRestClientTest {
  @Test void createsMergeRequestWithTokenHeaderAndParsesResponse() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); server.createContext("/api/v4/projects/42/merge_requests", exchange -> { assertThat(exchange.getRequestHeaders().getFirst("PRIVATE-TOKEN")).isEqualTo("token-value"); String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8); assertThat(body).contains("source_branch", "forgecore/req/run").contains("target_branch", "main"); byte[] response = "{\"iid\":7,\"web_url\":\"http://gitlab/mr/7\",\"state\":\"opened\",\"source_branch\":\"forgecore/req/run\",\"target_branch\":\"main\",\"sha\":\"abc123\"}".getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(201, response.length); exchange.getResponseBody().write(response); exchange.close(); }); server.start();
    try { var client = new GitLabRestClient(new ObjectMapper(), ref -> "token-value"); var mr = client.createMergeRequest("http://127.0.0.1:" + server.getAddress().getPort(), 42, "env:GITLAB_TOKEN", "forgecore/req/run", "main", "Delivery", "Body"); assertThat(mr.iid()).isEqualTo(7); assertThat(mr.webUrl()).isEqualTo("http://gitlab/mr/7"); assertThat(mr.sha()).isEqualTo("abc123"); } finally { server.stop(0); }
  }
}

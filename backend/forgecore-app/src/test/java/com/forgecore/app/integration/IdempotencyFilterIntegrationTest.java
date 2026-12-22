package com.forgecore.app.integration;
import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.persistence.TenantDatabase;
import com.forgecore.app.security.IdempotencyFilter;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;
class IdempotencyFilterIntegrationTest {
  @Test void replaysCompletedResponsesAndRejectsConflicts() throws Exception {
    try (EmbeddedPostgres pg = EmbeddedPostgres.builder().start()) {
      JdbcTemplate jdbc = new JdbcTemplate(pg.getPostgresDatabase());
      for (String migration : List.of("V001__forgecore_core_schema.sql","V002__row_level_security.sql","V003__local_identity_and_approval.sql","V006__function_search_path_hardening.sql")) jdbc.execute(new ClassPathResource("db/migration/" + migration).getContentAsString(StandardCharsets.UTF_8));
      TenantDatabase db = new TenantDatabase(jdbc, new TransactionTemplate(new DataSourceTransactionManager(pg.getPostgresDatabase())));
      UUID org = UUID.randomUUID(), user = UUID.randomUUID();
      jdbc.update("INSERT INTO forgecore.fc_organization(id, code, name, status) VALUES (?, 'IDEM', 'Idempotency', 'active')", org);
      jdbc.update("INSERT INTO forgecore.fc_user(id, organization_id, username, display_name, email, status) VALUES (?, ?, 'tester', 'Tester', 'tester@example.test', 'active')", user, org);
      Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject(user.toString()).claim("org_id", org.toString()).claim("roles", List.of("ADMIN")).build();
      AbstractAuthenticationToken auth = new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")), "tester");
      SecurityContextHolder.getContext().setAuthentication(auth);
      try {
        TestFilter filter = new TestFilter(db, new ObjectMapper().findAndRegisterModules());
        AtomicInteger calls = new AtomicInteger();
        FilterChain chain = (request, response) -> { calls.incrementAndGet(); jakarta.servlet.http.HttpServletResponse out = (jakarta.servlet.http.HttpServletResponse) response; out.setStatus(201); out.setContentType("application/json;charset=UTF-8"); out.getWriter().write("{\"ok\":true}"); };
        MockHttpServletResponse first = invoke(filter, "{\"name\":\"one\"}", "key-12345678", chain);
        assertThat(first.getStatus()).isEqualTo(201); assertThat(first.getContentAsString()).isEqualTo("{\"ok\":true}");
        MockHttpServletResponse replay = invoke(filter, "{\"name\":\"one\"}", "key-12345678", chain);
        assertThat(replay.getStatus()).isEqualTo(201); assertThat(replay.getContentAsString()).isEqualTo("{\"ok\": true}"); assertThat(replay.getHeader("Idempotency-Replayed")).isEqualTo("true"); assertThat(calls).hasValue(1);
        MockHttpServletResponse conflict = invoke(filter, "{\"name\":\"two\"}", "key-12345678", chain);
        assertThat(conflict.getStatus()).isEqualTo(409); assertThat(conflict.getContentAsString()).contains("IDEMPOTENCY_CONFLICT"); assertThat(calls).hasValue(1);
        MockHttpServletResponse bad = invoke(filter, "{}", "short", chain);
        assertThat(bad.getStatus()).isEqualTo(400); assertThat(calls).hasValue(1);
        AtomicInteger failedOnce = new AtomicInteger();
        FilterChain flaky = (request, response) -> { if (failedOnce.getAndIncrement() == 0) throw new IllegalStateException("transient"); jakarta.servlet.http.HttpServletResponse out = (jakarta.servlet.http.HttpServletResponse) response; out.setStatus(200); out.getWriter().write("{\"retried\":true}"); };
        assertThatThrownBy(() -> invoke(filter, "{\"retry\":true}", "retry-12345678", flaky)).isInstanceOf(ServletException.class);
        MockHttpServletResponse retried = invoke(filter, "{\"retry\":true}", "retry-12345678", flaky);
        assertThat(retried.getStatus()).isEqualTo(200); assertThat(retried.getContentAsString()).isEqualTo("{\"retried\":true}"); assertThat(failedOnce).hasValue(2);
 AtomicInteger longCalls = new AtomicInteger();
 FilterChain longChain = (request, response) -> { longCalls.incrementAndGet(); jakarta.servlet.http.HttpServletResponse out = (jakarta.servlet.http.HttpServletResponse) response; out.setStatus(200); out.getWriter().write("{\"long\":true}"); };
 MockHttpServletRequest longRequest = new MockHttpServletRequest("POST", "/api/v1/agents/11111111-1111-1111-1111-111111111111/versions/22222222-2222-2222-2222-222222222222/publish");
 longRequest.setContentType("application/json"); longRequest.setContent("{}".getBytes(StandardCharsets.UTF_8)); longRequest.addHeader("Idempotency-Key", "long-key-12345678");
 MockHttpServletResponse longResponse = new MockHttpServletResponse();
 filter.invoke(longRequest, longResponse, longChain);
 assertThat(longResponse.getStatus()).isEqualTo(200); assertThat(longCalls).hasValue(1);
      } finally { SecurityContextHolder.clearContext(); }
    }
  }
  private MockHttpServletResponse invoke(TestFilter filter, String body, String key, FilterChain chain) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/projects");
    request.setContentType("application/json"); request.setContent(body.getBytes(StandardCharsets.UTF_8)); request.addHeader("Idempotency-Key", key);
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.invoke(request, response, chain);
    return response;
  }
  static final class TestFilter extends IdempotencyFilter {
    TestFilter(TenantDatabase db, ObjectMapper json) { super(db, json); }
    void invoke(MockHttpServletRequest request, MockHttpServletResponse response, FilterChain chain) throws Exception { doFilterInternal(request, response, chain); }
  }
}

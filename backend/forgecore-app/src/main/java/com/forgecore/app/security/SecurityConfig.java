package com.forgecore.app.security;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.auth.JwtService;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.*;
import org.springframework.context.annotation.*;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
@Configuration @EnableMethodSecurity
public class SecurityConfig {
  @Bean PasswordEncoder passwordEncoder() { return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8(); }
  @Bean Converter<Jwt, AbstractAuthenticationToken> jwtAuthenticationConverter() { JwtAuthenticationConverter converter = new JwtAuthenticationConverter(); converter.setJwtGrantedAuthoritiesConverter(jwt -> { List<org.springframework.security.core.GrantedAuthority> authorities = new ArrayList<>(); List<String> roles = jwt.getClaimAsStringList("roles"); if (roles != null) roles.forEach(role -> authorities.add(new SimpleGrantedAuthority("ROLE_" + role))); return authorities; }); return converter; }
  @Bean SecurityFilterChain securityFilterChain(HttpSecurity http, JwtService jwt, Converter<Jwt, AbstractAuthenticationToken> converter, ObjectMapper json) throws Exception {
    return http.csrf(csrf -> csrf.disable()).sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
      .authorizeHttpRequests(auth -> auth.requestMatchers("/api/v1/health", "/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/logout", "/api/v1/webhooks/gitlab", "/actuator/health").permitAll().anyRequest().authenticated())
      .exceptionHandling(ex -> ex.authenticationEntryPoint((request, response, failure) -> writeProblem(json, response, 401, "UNAUTHENTICATED", "Authentication is required")).accessDeniedHandler((request, response, failure) -> writeProblem(json, response, 403, "PERMISSION_DENIED", "Insufficient permission")))
      .oauth2ResourceServer(oauth -> oauth.jwt(jwtConfigurer -> jwtConfigurer.decoder(jwt.decoder()).jwtAuthenticationConverter(converter))).build();
  }
  private static void writeProblem(ObjectMapper json, HttpServletResponse response, int status, String code, String detail) throws IOException { response.setStatus(status); response.setContentType("application/problem+json;charset=UTF-8"); json.writeValue(response.getWriter(), Map.of("title", status == 401 ? "Unauthorized" : "Forbidden", "status", status, "code", code, "detail", detail)); }
}

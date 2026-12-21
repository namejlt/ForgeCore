package com.forgecore.app.agent;
import com.forgecore.app.common.CurrentOrganization;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/agents")
public class AgentController {
  private final AgentService service; public AgentController(AgentService service) { this.service = service; }
  @GetMapping public List<Map<String,Object>> list(Authentication auth) { return service.list(CurrentOrganization.require(auth)); }
  @PostMapping public Map<String,Object> create(@AuthenticationPrincipal Jwt jwt, Authentication auth, @Valid @RequestBody AgentService.AgentRequest request) { return service.create(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @GetMapping("/{agentId}/versions") public List<Map<String,Object>> versions(@PathVariable UUID agentId, Authentication auth) { return service.versions(CurrentOrganization.require(auth), agentId); }
  @PostMapping("/{agentId}/versions") public Map<String,Object> createVersion(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID agentId, @Valid @RequestBody AgentService.VersionRequest request) { return service.createVersion(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), agentId, request); }
}

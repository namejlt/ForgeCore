package com.forgecore.app.agent;
import com.forgecore.app.common.CurrentOrganization;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/agents")
public class AgentController {
  private final AgentService service; private final AgentEvaluationService evaluations;
  public AgentController(AgentService service, AgentEvaluationService evaluations) { this.service = service; this.evaluations = evaluations; }
  @GetMapping public List<Map<String,Object>> list(@AuthenticationPrincipal Jwt jwt, Authentication auth) { return service.listVisible(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), CurrentOrganization.isAdmin(jwt)); }
  @PostMapping @PreAuthorize("@projectAccess.isAdmin(authentication) or (#request.projectId() != null and @projectAccess.can(authentication,#request.projectId()))") public Map<String,Object> create(@AuthenticationPrincipal Jwt jwt, Authentication auth, @Valid @RequestBody AgentService.AgentRequest request) { return service.create(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @GetMapping("/{agentId}/versions") @PreAuthorize("@projectAccess.canAgent(authentication,#agentId)") public List<Map<String,Object>> versions(@PathVariable UUID agentId, Authentication auth) { return service.versions(CurrentOrganization.require(auth), agentId); }
  @PostMapping("/{agentId}/versions") @PreAuthorize("@projectAccess.canAgent(authentication,#agentId)") public Map<String,Object> createVersion(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID agentId, @Valid @RequestBody AgentService.VersionRequest request) { return service.createVersion(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), agentId, request); }
  @PostMapping("/{agentId}/versions/{versionId}/publish") @PreAuthorize("@projectAccess.canAgent(authentication,#agentId)") public Map<String,Object> publish(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID agentId, @PathVariable UUID versionId) { return service.publishVersion(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), agentId, versionId); }
  @PostMapping("/{agentId}/versions/{versionId}/evaluate") @PreAuthorize("@projectAccess.canAgent(authentication,#agentId)") public AgentEvaluationService.EvaluationReport evaluate(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID agentId, @PathVariable UUID versionId, @RequestBody AgentEvaluationService.EvaluationRequest request) { return evaluations.evaluate(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), agentId, versionId, request); }
}

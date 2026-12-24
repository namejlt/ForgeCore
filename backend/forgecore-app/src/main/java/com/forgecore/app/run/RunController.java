package com.forgecore.app.run;
import com.forgecore.app.common.CurrentOrganization;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/runs")
public class RunController {
  private final RunService service; private final RunStreamService streams; public RunController(RunService service, RunStreamService streams) { this.service = service; this.streams = streams; }
  @GetMapping public List<Map<String,Object>> list(@AuthenticationPrincipal Jwt jwt, Authentication auth) { return service.listVisible(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), CurrentOrganization.isAdmin(jwt)); }
  @PostMapping @PreAuthorize("@projectAccess.canCreateRun(authentication,#request.projectId())") public Map<String,Object> create(@AuthenticationPrincipal Jwt jwt, Authentication auth, @Valid @RequestBody RunService.CreateRun request) { return service.create(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @GetMapping("/{runId}") @PreAuthorize("@projectAccess.canRun(authentication,#runId)") public Map<String,Object> get(@PathVariable UUID runId, Authentication auth) { return service.get(CurrentOrganization.require(auth), runId); }
  @PostMapping("/{runId}/pause") @PreAuthorize("@projectAccess.canRun(authentication,#runId)") public Map<String,Object> pause(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID runId) { return service.transition(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), runId, "pause"); }
  @PostMapping("/{runId}/resume") @PreAuthorize("@projectAccess.canRun(authentication,#runId)") public Map<String,Object> resume(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID runId) { return service.transition(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), runId, "resume"); }
  @PostMapping("/{runId}/cancel") @PreAuthorize("@projectAccess.canRun(authentication,#runId)") public Map<String,Object> cancel(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID runId) { return service.transition(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), runId, "cancel"); }
  @PostMapping("/{runId}/retry") @PreAuthorize("@projectAccess.canRun(authentication,#runId)") public Map<String,Object> retry(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID runId, @RequestBody(required = false) RunService.RetryRun request) { return service.retry(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), runId, request); }
  @GetMapping(value = "/{runId}/stream", produces = org.springframework.http.MediaType.TEXT_EVENT_STREAM_VALUE) @PreAuthorize("@projectAccess.canRun(authentication,#runId)") public org.springframework.web.servlet.mvc.method.annotation.SseEmitter stream(@PathVariable UUID runId, Authentication auth) { return streams.stream(CurrentOrganization.require(auth), runId); }
  @PostMapping("/{runId}/reconcile") @PreAuthorize("@projectAccess.canRun(authentication,#runId)") public Map<String,Object> reconcile(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID runId) { return service.reconcile(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), runId); }
  @GetMapping("/{runId}/nodes") @PreAuthorize("@projectAccess.canRun(authentication,#runId)") public List<Map<String,Object>> nodes(@PathVariable UUID runId, Authentication auth) { return service.nodes(CurrentOrganization.require(auth), runId); }
  @GetMapping("/{runId}/events") @PreAuthorize("@projectAccess.canRun(authentication,#runId)") public List<Map<String,Object>> events(@PathVariable UUID runId, Authentication auth) { return service.events(CurrentOrganization.require(auth), runId); }
}

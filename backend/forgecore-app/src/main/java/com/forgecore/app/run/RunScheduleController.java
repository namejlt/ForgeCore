package com.forgecore.app.run;

import com.forgecore.app.common.CurrentOrganization;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/run-schedules")
public class RunScheduleController {
  private final RunScheduleService service;

  public RunScheduleController(RunScheduleService service) { this.service = service; }

  @GetMapping
  @PreAuthorize("isAuthenticated()")
  public List<Map<String,Object>> list(@RequestParam(required = false) UUID projectId, Authentication auth) {
    return service.list(CurrentOrganization.require(auth), projectId);
  }

  @PostMapping
  @PreAuthorize("@projectAccess.canCreateRun(authentication,#request.projectId())")
  public Map<String,Object> create(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody RunScheduleService.CreateSchedule request) {
    return service.create(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request);
  }

  @PatchMapping("/{scheduleId}")
  @PreAuthorize("@projectAccess.canRunSchedule(authentication,#scheduleId)")
  public Map<String,Object> setEnabled(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID scheduleId, @RequestBody SetEnabledRequest request) {
    if (request == null || request.enabled() == null) throw new IllegalArgumentException("enabled is required");
    return service.setEnabled(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), scheduleId, request.enabled());
  }

  @DeleteMapping("/{scheduleId}")
  @PreAuthorize("@projectAccess.canRunSchedule(authentication,#scheduleId)")
  public void delete(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID scheduleId) {
    service.delete(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), scheduleId);
  }

  @PostMapping("/{scheduleId}/trigger")
  @PreAuthorize("@projectAccess.canRunSchedule(authentication,#scheduleId)")
  public Map<String,Object> trigger(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID scheduleId) {
    return service.trigger(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), scheduleId);
  }

  public record SetEnabledRequest(Boolean enabled) {}
}

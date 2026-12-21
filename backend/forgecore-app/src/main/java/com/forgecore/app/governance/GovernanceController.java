package com.forgecore.app.governance;
import com.forgecore.app.common.CurrentOrganization;
import java.time.Instant;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1")
public class GovernanceController {
  private final GovernanceService service; public GovernanceController(GovernanceService service) { this.service = service; }
  @GetMapping("/notifications") public List<GovernanceService.NotificationView> notifications(@RequestParam(defaultValue = "false") boolean unreadOnly, @AuthenticationPrincipal Jwt jwt, Authentication auth) { return service.notifications(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), unreadOnly); }
  @PostMapping("/notifications/{notificationId}/read") public GovernanceService.NotificationView read(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID notificationId) { return service.markRead(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), notificationId); }
  @GetMapping("/audit-events") @PreAuthorize("@projectAccess.isAdmin(authentication) or (#projectId != null and @projectAccess.can(authentication,#projectId))") public List<GovernanceService.AuditEventView> audit(@RequestParam(required = false) UUID projectId, @RequestParam(required = false) UUID runId, @RequestParam(required = false) String action, @RequestParam(defaultValue = "100") int limit, Authentication auth) { return service.auditEvents(CurrentOrganization.require(auth), projectId, runId, action, limit); }
  @GetMapping("/analytics/cost") @PreAuthorize("@projectAccess.isAdmin(authentication) or (#projectId != null and @projectAccess.can(authentication,#projectId))") public GovernanceService.CostSummary cost(@RequestParam(required = false) UUID projectId, @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to, Authentication auth) { return service.cost(CurrentOrganization.require(auth), projectId, from, to); }
  @GetMapping("/analytics/throughput") @PreAuthorize("@projectAccess.isAdmin(authentication) or (#projectId != null and @projectAccess.can(authentication,#projectId))") public GovernanceService.ThroughputSummary throughput(@RequestParam(required = false) UUID projectId, @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to, Authentication auth) { return service.throughput(CurrentOrganization.require(auth), projectId, from, to); }
}

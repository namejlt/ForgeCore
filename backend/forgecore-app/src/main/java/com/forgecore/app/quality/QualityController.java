package com.forgecore.app.quality;
import com.forgecore.app.common.CurrentOrganization;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1")
public class QualityController {
  private final QualityService service; public QualityController(QualityService service) { this.service = service; }
  @GetMapping("/quality/rules") @PreAuthorize("@projectAccess.isAdmin(authentication) or (#projectId != null and @projectAccess.can(authentication,#projectId))") public List<QualityService.RuleView> rules(@RequestParam(required = false) UUID projectId, Authentication auth) { return service.rules(CurrentOrganization.require(auth), projectId); }
  @PostMapping("/quality/rules") @PreAuthorize("@projectAccess.isAdmin(authentication) or (#request.projectId() != null and @projectAccess.can(authentication,#request.projectId()))") public QualityService.RuleView upsertRule(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody QualityService.RuleRequest request) { return service.upsertRule(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @PostMapping("/quality/checks") @PreAuthorize("@projectAccess.can(authentication,#request.projectId())") public QualityService.CheckView recordCheck(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody QualityService.CheckRequest request) { return service.recordCheck(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @GetMapping("/runs/{runId}/quality") @PreAuthorize("@projectAccess.canRun(authentication,#runId)") public QualityService.QualityReportView report(@PathVariable UUID runId, Authentication auth) { return service.report(CurrentOrganization.require(auth), runId); }
  @PostMapping("/quality/checks/{checkId}/waivers") @PreAuthorize("@projectAccess.canCheck(authentication,#checkId)") public QualityService.WaiverView waive(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID checkId, @RequestBody QualityService.WaiverRequest request) { return service.waive(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), checkId, request); }
  @GetMapping("/tests/cases") @PreAuthorize("@projectAccess.isAdmin(authentication) or (#projectId != null and @projectAccess.can(authentication,#projectId))") public List<QualityService.TestCaseView> testCases(@RequestParam(required = false) UUID projectId, Authentication auth) { return service.testCases(CurrentOrganization.require(auth), projectId); }
  @PostMapping("/tests/cases") @PreAuthorize("@projectAccess.can(authentication,#request.projectId())") public QualityService.TestCaseView createTestCase(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody QualityService.TestCaseRequest request) { return service.createTestCase(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @GetMapping("/tests/executions") @PreAuthorize("@projectAccess.canRun(authentication,#runId)") public List<QualityService.TestExecutionView> executions(@RequestParam UUID runId, Authentication auth) { return service.executions(CurrentOrganization.require(auth), runId); }
  @PostMapping("/tests/executions") @PreAuthorize("@projectAccess.can(authentication,#request.projectId())") public QualityService.TestExecutionView recordExecution(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody QualityService.ExecutionRequest request) { return service.recordExecution(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
}

package com.forgecore.app.requirement;
import com.forgecore.app.common.CurrentOrganization;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/requirements")
public class RequirementController {
  private final RequirementService service; public RequirementController(RequirementService service) { this.service = service; }
  @GetMapping public List<RequirementView> list(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) UUID projectId, @RequestParam(required = false) String status, Authentication auth) { return service.listVisible(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), CurrentOrganization.isAdmin(jwt), projectId, status); }
  @PostMapping @PreAuthorize("@projectAccess.can(authentication,#request.projectId())") public RequirementDetail create(@AuthenticationPrincipal Jwt jwt, Authentication auth, @Valid @RequestBody RequirementService.CreateRequirement request) { return service.create(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @GetMapping("/{requirementId}") @PreAuthorize("@projectAccess.canRequirement(authentication,#requirementId)") public RequirementDetail get(@PathVariable UUID requirementId, Authentication auth) { return service.get(CurrentOrganization.require(auth), requirementId); }
  @GetMapping("/{requirementId}/versions") @PreAuthorize("@projectAccess.canRequirement(authentication,#requirementId)") public List<RequirementVersionView> versions(@PathVariable UUID requirementId, Authentication auth) { return service.get(CurrentOrganization.require(auth), requirementId).versions(); }
  @PostMapping("/{requirementId}/versions") @PreAuthorize("@projectAccess.canRequirement(authentication,#requirementId)") public RequirementVersionView revise(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID requirementId, @RequestBody RequirementService.RevisionRequest request) { return service.addVersion(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), requirementId, request); }
  @GetMapping("/{requirementId}/versions/{fromVersion}/diff/{toVersion}") @PreAuthorize("@projectAccess.canRequirement(authentication,#requirementId)") public RequirementService.RequirementDiff compare(@PathVariable UUID requirementId, @PathVariable int fromVersion, @PathVariable int toVersion, Authentication auth) { return service.compareVersions(CurrentOrganization.require(auth), requirementId, fromVersion, toVersion); }
  @PostMapping("/{requirementId}/terminate") @PreAuthorize("@projectAccess.canRequirement(authentication,#requirementId)") public RequirementView terminate(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID requirementId, @RequestParam(required = false) String reason) { return service.terminate(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), requirementId, reason); }
  @PostMapping("/{requirementId}/analyze") @PreAuthorize("@projectAccess.canRequirement(authentication,#requirementId)") public AnalysisAccepted analyze(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID requirementId, @RequestBody RequirementService.AnalyzeRequest request) { return service.analyze(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), requirementId, request); }
}

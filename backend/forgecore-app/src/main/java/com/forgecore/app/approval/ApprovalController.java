package com.forgecore.app.approval;
import com.forgecore.app.common.CurrentOrganization;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/approvals")
public class ApprovalController {
  private final ApprovalService service; public ApprovalController(ApprovalService service) { this.service = service; }
  @GetMapping("/{approvalId}") @PreAuthorize("@projectAccess.canApproval(authentication,#approvalId)") public Map<String,Object> detail(@PathVariable UUID approvalId, Authentication auth) { return service.detail(CurrentOrganization.require(auth), approvalId); }
  @GetMapping("/{approvalId}/history") @PreAuthorize("@projectAccess.canApproval(authentication,#approvalId)") public Map<String,Object> history(@PathVariable UUID approvalId, Authentication auth) { return service.detail(CurrentOrganization.require(auth), approvalId); }
  @GetMapping("/pending") public List<Map<String,Object>> pending(@AuthenticationPrincipal Jwt jwt, Authentication auth) { return service.pending(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), CurrentOrganization.isAdmin(jwt)); }
  @PostMapping("/{approvalId}/decide") @PreAuthorize("@projectAccess.canApproval(authentication,#approvalId)") public Map<String,Object> decide(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID approvalId, @Valid @RequestBody ApprovalService.DecideRequest request) { return service.decide(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), CurrentOrganization.isAdmin(jwt), approvalId, request); }
  @PostMapping("/{approvalId}/information") @PreAuthorize("@projectAccess.canApproval(authentication,#approvalId)") public Map<String,Object> provideInformation(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID approvalId, @Valid @RequestBody ApprovalService.InformationRequest request) { return service.respondInformation(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), CurrentOrganization.isAdmin(jwt), approvalId, request); }
}

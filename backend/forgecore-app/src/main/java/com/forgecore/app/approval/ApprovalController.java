package com.forgecore.app.approval;
import com.forgecore.app.common.CurrentOrganization;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/approvals")
public class ApprovalController {
  private final ApprovalService service; public ApprovalController(ApprovalService service) { this.service = service; }
  @GetMapping("/pending") public List<Map<String,Object>> pending(@AuthenticationPrincipal Jwt jwt, Authentication auth) { return service.pending(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject())); }
  @PostMapping("/{approvalId}/decide") public Map<String,Object> decide(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID approvalId, @Valid @RequestBody ApprovalService.DecideRequest request) { return service.decide(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), approvalId, request); }
}

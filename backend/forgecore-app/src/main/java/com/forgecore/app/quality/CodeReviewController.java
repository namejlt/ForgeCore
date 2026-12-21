package com.forgecore.app.quality;
import com.forgecore.app.common.CurrentOrganization;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/code-reviews")
public class CodeReviewController {
  private final CodeReviewService service; public CodeReviewController(CodeReviewService service) { this.service = service; }
  @GetMapping @PreAuthorize("@projectAccess.isAdmin(authentication) or (#projectId != null and @projectAccess.can(authentication,#projectId))") public List<CodeReviewService.CodeReviewView> list(@RequestParam(required = false) UUID projectId, @RequestParam(required = false) String status, Authentication auth) { return service.list(CurrentOrganization.require(auth), projectId, status); }
  @PostMapping @PreAuthorize("@projectAccess.can(authentication,#request.projectId())") public CodeReviewService.CodeReviewView create(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody CodeReviewService.CreateReview request) { return service.create(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @PostMapping("/{reviewId}/decide") @PreAuthorize("@projectAccess.canReview(authentication,#reviewId)") public CodeReviewService.CodeReviewView decide(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID reviewId, @RequestBody CodeReviewService.Decide request) { return service.decide(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), reviewId, request); }
}

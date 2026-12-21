package com.forgecore.app.project;
import com.forgecore.app.common.CurrentOrganization;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/projects/{projectId}/repositories")
public class RepositoryController {
  private final RepositoryService service; public RepositoryController(RepositoryService service) { this.service = service; }
  @GetMapping @PreAuthorize("@projectAccess.can(authentication,#projectId)") public List<RepositoryView> list(@PathVariable UUID projectId, Authentication auth) { return service.list(CurrentOrganization.require(auth), projectId); }
  @PostMapping @PreAuthorize("@projectAccess.can(authentication,#projectId)") public RepositoryView link(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID projectId, @RequestBody RepositoryService.LinkRepository request) { return service.link(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), projectId, request); }
  @PostMapping("/{repositoryId}/check") @PreAuthorize("@projectAccess.can(authentication,#projectId)") public RepositoryService.RepositoryCheck check(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID projectId, @PathVariable UUID repositoryId) { return service.check(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), projectId, repositoryId); }
  @DeleteMapping("/{repositoryId}") @PreAuthorize("@projectAccess.can(authentication,#projectId)") public void unlink(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID projectId, @PathVariable UUID repositoryId) { service.unlink(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), projectId, repositoryId); }
}

package com.forgecore.app.secret;
import com.forgecore.app.common.CurrentOrganization;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/credential-bindings")
public class CredentialBindingController {
  private final CredentialBindingService service; public CredentialBindingController(CredentialBindingService service) { this.service = service; }
  @GetMapping @PreAuthorize("@projectAccess.isAdmin(authentication) or (#projectId != null and @projectAccess.can(authentication,#projectId))") public List<CredentialBindingService.BindingView> list(@RequestParam(required = false) UUID projectId, Authentication auth) { return service.list(CurrentOrganization.require(auth), projectId); }
  @PostMapping @PreAuthorize("@projectAccess.isAdmin(authentication) or (#request.projectId() != null and @projectAccess.can(authentication,#request.projectId()))") public CredentialBindingService.BindingView create(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody CredentialBindingService.CreateBinding request) { return service.create(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @PostMapping("/{bindingId}/disable") @PreAuthorize("@projectAccess.isAdmin(authentication)") public void disable(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID bindingId) { service.disable(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), bindingId); }
}

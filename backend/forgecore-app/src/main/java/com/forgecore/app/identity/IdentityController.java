package com.forgecore.app.identity;
import com.forgecore.app.common.CurrentOrganization;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1") @PreAuthorize("hasRole('ADMIN')")
public class IdentityController {
  private final IdentityService service; public IdentityController(IdentityService service) { this.service = service; }
  @GetMapping("/users") public List<IdentityService.UserView> users(Authentication auth) { return service.users(CurrentOrganization.require(auth)); }
  @PostMapping("/users") public IdentityService.UserView createUser(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody IdentityService.CreateUser request) { return service.createUser(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @PostMapping("/users/{userId}/roles/{roleCode}") public void assignRole(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID userId, @PathVariable String roleCode) { service.assignRole(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), userId, roleCode); }
  @GetMapping("/roles") public List<IdentityService.RoleView> roles(Authentication auth) { return service.roles(CurrentOrganization.require(auth)); }
  @PostMapping("/roles") public IdentityService.RoleView createRole(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody IdentityService.CreateRole request) { return service.createRole(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @GetMapping("/permissions") public List<Map<String,Object>> permissions() { return service.permissions(); }
  @GetMapping("/projects/{projectId}/members") public List<IdentityService.MemberView> members(@PathVariable UUID projectId, Authentication auth) { return service.projectMembers(CurrentOrganization.require(auth), projectId); }
  @PostMapping("/projects/{projectId}/members") public IdentityService.MemberView addMember(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID projectId, @RequestBody IdentityService.AddMember request) { return service.addProjectMember(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), projectId, request); }
}

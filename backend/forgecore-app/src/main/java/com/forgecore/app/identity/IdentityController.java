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
  @GetMapping("/organizations/current") public IdentityService.OrganizationView organization(Authentication auth) { return service.organization(CurrentOrganization.require(auth)); }
  @PatchMapping("/organizations/current") public IdentityService.OrganizationView updateOrganization(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody IdentityService.OrganizationUpdate request) { return service.updateOrganization(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @GetMapping("/departments") public List<IdentityService.DepartmentView> departments(Authentication auth) { return service.departments(CurrentOrganization.require(auth)); }
  @PostMapping("/departments") public IdentityService.DepartmentView createDepartment(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody IdentityService.CreateDepartment request) { return service.createDepartment(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @PatchMapping("/departments/{departmentId}/status/{status}") public IdentityService.DepartmentView departmentStatus(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID departmentId, @PathVariable String status) { return service.setDepartmentStatus(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), departmentId, status); }
  @GetMapping("/users") public List<IdentityService.UserView> users(Authentication auth) { return service.users(CurrentOrganization.require(auth)); }
  @PostMapping("/users") public IdentityService.UserView createUser(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody IdentityService.CreateUser request) { return service.createUser(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @PatchMapping("/users/{userId}") public IdentityService.UserView updateUser(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID userId, @RequestBody IdentityService.UpdateUser request) { return service.updateUser(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), userId, request); }
  @PatchMapping("/users/{userId}/status/{status}") public IdentityService.UserView userStatus(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID userId, @PathVariable String status) { return service.setUserStatus(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), userId, status); }
  @PostMapping("/users/{userId}/reset-password") public void resetPassword(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID userId, @RequestBody IdentityService.ResetPassword request) { service.resetPassword(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), userId, request); }
  @PostMapping("/users/{userId}/roles/{roleCode}") public void assignRole(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID userId, @PathVariable String roleCode) { service.assignRole(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), userId, roleCode); }
  @GetMapping("/roles") public List<IdentityService.RoleView> roles(Authentication auth) { return service.roles(CurrentOrganization.require(auth)); }
  @PostMapping("/roles") public IdentityService.RoleView createRole(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody IdentityService.CreateRole request) { return service.createRole(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @GetMapping("/permissions") public List<Map<String,Object>> permissions() { return service.permissions(); }
  @GetMapping("/projects/{projectId}/members") public List<IdentityService.MemberView> members(@PathVariable UUID projectId, Authentication auth) { return service.projectMembers(CurrentOrganization.require(auth), projectId); }
  @PostMapping("/projects/{projectId}/members") public IdentityService.MemberView addMember(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID projectId, @RequestBody IdentityService.AddMember request) { return service.addProjectMember(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), projectId, request); }
}

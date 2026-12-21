package com.forgecore.app.project;
import com.forgecore.app.common.CurrentOrganization;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/projects")
public class ProjectController {
  private final ProjectService service; public ProjectController(ProjectService service) { this.service = service; }
  @GetMapping public List<Map<String,Object>> list(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestParam(required = false) String status) { return service.listVisible(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), CurrentOrganization.isAdmin(jwt), status); }
  @PostMapping public Map<String,Object> create(@AuthenticationPrincipal Jwt jwt, Authentication auth, @Valid @RequestBody CreateProject body) { return service.create(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), new ProjectService.ProjectRequest(body.projectKey(), body.name(), body.description(), body.defaultBranch())); }
  @GetMapping("/{projectId}") @PreAuthorize("@projectAccess.can(authentication,#projectId)") public Map<String,Object> get(@PathVariable UUID projectId, Authentication auth) { return service.get(CurrentOrganization.require(auth), projectId); }
  @PatchMapping("/{projectId}") @PreAuthorize("@projectAccess.canManageProject(authentication,#projectId)") public Map<String,Object> update(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID projectId, @RequestBody ProjectService.UpdateProject request) { return service.update(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), projectId, request); }
  @PostMapping("/{projectId}/pause") @PreAuthorize("@projectAccess.canManageProject(authentication,#projectId)") public Map<String,Object> pause(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID projectId) { return service.setStatus(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), projectId, "paused"); }
  @PostMapping("/{projectId}/activate") @PreAuthorize("@projectAccess.can(authentication,#projectId)") public Map<String,Object> activate(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID projectId) { return service.setStatus(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), projectId, "active"); }
  @PostMapping("/{projectId}/archive") @PreAuthorize("@projectAccess.canManageProject(authentication,#projectId)") public Map<String,Object> archive(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID projectId) { return service.setStatus(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), projectId, "archived"); }
  public record CreateProject(@NotBlank String projectKey, @NotBlank String name, String description, String defaultBranch) {}
}

package com.forgecore.app.task;
import com.forgecore.app.artifact.ArtifactService;
import com.forgecore.app.artifact.ArtifactView;
import com.forgecore.app.common.CurrentOrganization;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/development-tasks")
public class DevelopmentTaskController {
  private final DevelopmentTaskService service; private final ArtifactService artifacts; public DevelopmentTaskController(DevelopmentTaskService service, ArtifactService artifacts) { this.service = service; this.artifacts = artifacts; }
  @GetMapping public List<DevelopmentTaskView> list(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) UUID projectId, @RequestParam(required = false) String status, Authentication auth) { return service.listVisible(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), CurrentOrganization.isAdmin(jwt), projectId, status); }
  @PostMapping("/plan") @PreAuthorize("@projectAccess.can(authentication,#request.projectId())") public List<DevelopmentTaskView> plan(@AuthenticationPrincipal Jwt jwt, Authentication auth, @Valid @RequestBody DevelopmentTaskService.CreatePlan request) { return service.createPlan(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request.projectId(), request.requirementId(), request.tasks()); }
  @GetMapping("/{taskId}") @PreAuthorize("@projectAccess.canTask(authentication,#taskId)") public DevelopmentTaskView get(@PathVariable UUID taskId, Authentication auth) { return service.get(CurrentOrganization.require(auth), taskId); }
  @GetMapping("/{taskId}/artifacts") @PreAuthorize("@projectAccess.canTask(authentication,#taskId)") public List<ArtifactView> artifacts(@PathVariable UUID taskId, Authentication auth) { return artifacts.listForTask(CurrentOrganization.require(auth), taskId); }
  @PostMapping("/{taskId}/retry") @PreAuthorize("@projectAccess.canTask(authentication,#taskId)") public DevelopmentTaskView retry(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID taskId) { return service.retry(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), taskId); }
}

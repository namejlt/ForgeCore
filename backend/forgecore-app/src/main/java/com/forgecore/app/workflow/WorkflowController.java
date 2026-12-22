package com.forgecore.app.workflow;
import com.forgecore.app.common.CurrentOrganization;
import com.forgecore.domain.workflow.ValidationReport;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1")
public class WorkflowController {
  private final WorkflowService service; public WorkflowController(WorkflowService service) { this.service = service; }
  @GetMapping("/workflows/templates") @PreAuthorize("isAuthenticated()") public List<Map<String,Object>> templates() { return service.templates(); }
  @GetMapping("/workflows") public List<Map<String,Object>> list(@AuthenticationPrincipal Jwt jwt, Authentication auth) { return service.listVisible(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), CurrentOrganization.isAdmin(jwt)); }
  @PostMapping("/workflows") @PreAuthorize("@projectAccess.isAdmin(authentication) or (#request.projectId() != null and @projectAccess.can(authentication,#request.projectId()))") public Map<String,Object> create(@AuthenticationPrincipal Jwt jwt, Authentication auth, @Valid @RequestBody WorkflowService.CreateWorkflow request) { return service.create(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @PostMapping("/workflows/from-template") @PreAuthorize("@projectAccess.can(authentication,#request.projectId())") public Map<String,Object> fromTemplate(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody WorkflowService.InstantiateTemplate request) { return service.instantiateTemplate(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @GetMapping("/workflows/{workflowId}/versions") @PreAuthorize("@projectAccess.canWorkflow(authentication,#workflowId)") public List<Map<String,Object>> versions(@PathVariable UUID workflowId, Authentication auth) { return service.versions(CurrentOrganization.require(auth), workflowId); }
  @PostMapping("/workflows/{workflowId}/versions") @PreAuthorize("@projectAccess.canWorkflow(authentication,#workflowId)") public Map<String,Object> createVersion(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID workflowId, @RequestBody WorkflowService.VersionRequest request) { return service.createVersion(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), workflowId, request); }
  @GetMapping("/workflow-versions/{versionId}") @PreAuthorize("@projectAccess.canWorkflowVersion(authentication,#versionId)") public Map<String,Object> getVersion(@PathVariable UUID versionId, Authentication auth) { return service.getVersion(CurrentOrganization.require(auth), versionId); }
  @GetMapping("/workflows/{workflowId}/versions/{versionId}/diff/{otherVersionId}") @PreAuthorize("@projectAccess.canWorkflow(authentication,#workflowId)") public Map<String,Object> diff(@PathVariable UUID workflowId, @PathVariable UUID versionId, @PathVariable UUID otherVersionId, Authentication auth) { return service.diff(CurrentOrganization.require(auth), workflowId, versionId, otherVersionId); }
  @PostMapping("/workflows/{workflowId}/versions/{versionId}/rollback") @PreAuthorize("@projectAccess.canWorkflow(authentication,#workflowId)") public Map<String,Object> rollback(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID workflowId, @PathVariable UUID versionId) { return service.rollback(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), workflowId, versionId); }
  @PostMapping("/workflow-versions/{versionId}/validate") @PreAuthorize("@projectAccess.canWorkflowVersion(authentication,#versionId)") public ValidationReport validate(@PathVariable UUID versionId, Authentication auth) { return service.validate(CurrentOrganization.require(auth), versionId); }
  @PostMapping("/workflow-versions/{versionId}/publish") @PreAuthorize("@projectAccess.canWorkflowVersion(authentication,#versionId)") public Map<String,Object> publish(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID versionId) { return service.publish(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), versionId); }
}

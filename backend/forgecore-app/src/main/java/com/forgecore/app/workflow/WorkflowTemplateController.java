package com.forgecore.app.workflow;

import com.forgecore.app.common.CurrentOrganization;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class WorkflowTemplateController {
  private final WorkflowTemplateService service;

  public WorkflowTemplateController(WorkflowTemplateService service) {
    this.service = service;
  }

  @GetMapping({"/workflows/templates", "/workflow-templates"})
  @PreAuthorize("isAuthenticated()")
  public List<Map<String,Object>> list(@RequestParam(required = false) UUID projectId, Authentication auth) {
    return service.list(CurrentOrganization.require(auth), projectId);
  }

  @GetMapping("/workflow-templates/{templateId}")
  @PreAuthorize("isAuthenticated()")
  public Map<String,Object> get(@PathVariable UUID templateId, Authentication auth) {
    return service.get(CurrentOrganization.require(auth), templateId);
  }

  @PostMapping("/workflow-templates")
  @PreAuthorize("@projectAccess.isAdmin(authentication) or (#request.projectId() != null and @projectAccess.can(authentication,#request.projectId()))")
  public Map<String,Object> create(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody WorkflowTemplateService.CreateTemplateRequest request) {
    return service.create(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request);
  }

  @PostMapping("/workflow-templates/{templateId}/versions")
  @PreAuthorize("@projectAccess.isAdmin(authentication)")
  public Map<String,Object> createVersion(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID templateId, @RequestBody WorkflowTemplateService.TemplateVersionRequest request) {
    return service.createVersion(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), templateId, request);
  }

  @PostMapping("/workflow-template-versions/{versionId}/publish")
  @PreAuthorize("@projectAccess.isAdmin(authentication)")
  public Map<String,Object> publish(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID versionId) {
    return service.publishVersion(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), versionId);
  }

  @GetMapping("/workflow-template-versions/{versionId}/export")
  @PreAuthorize("isAuthenticated()")
  public Map<String,Object> export(@PathVariable UUID versionId, Authentication auth) {
    return service.exportVersion(CurrentOrganization.require(auth), versionId);
  }

  @PostMapping("/workflow-templates/import")
  @PreAuthorize("@projectAccess.isAdmin(authentication)")
  public Map<String,Object> importTemplate(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody WorkflowTemplateService.ImportTemplateRequest request) {
    return service.importTemplate(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request);
  }

  @PostMapping("/workflow-template-versions/{versionId}/preflight")
  @PreAuthorize("@projectAccess.isAdmin(authentication) or (#projectId != null and @projectAccess.can(authentication,#projectId))")
  public Map<String,Object> preflight(@PathVariable UUID versionId, @RequestParam(required = false) UUID projectId, @RequestParam(required = false) String executorKind, @RequestParam(required = false) String model, Authentication auth) {
    return service.preflight(CurrentOrganization.require(auth), versionId, projectId, executorKind, model);
  }

  @PostMapping("/workflows/{workflowId}/versions/{versionId}/save-as-template")
  @PreAuthorize("@projectAccess.canWorkflow(authentication,#workflowId)")
  public Map<String,Object> saveAsTemplate(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID workflowId, @PathVariable UUID versionId, @RequestBody(required = false) WorkflowTemplateService.SaveAsTemplateRequest request) {
    return service.saveWorkflowAsTemplate(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), workflowId, versionId, request);
  }
}

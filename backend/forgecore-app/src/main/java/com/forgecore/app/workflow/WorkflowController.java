package com.forgecore.app.workflow;
import com.forgecore.app.common.CurrentOrganization;
import com.forgecore.domain.workflow.ValidationReport;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1")
public class WorkflowController {
  private final WorkflowService service; public WorkflowController(WorkflowService service) { this.service = service; }
  @GetMapping("/workflows") public List<Map<String,Object>> list(Authentication auth) { return service.list(CurrentOrganization.require(auth)); }
  @PostMapping("/workflows") public Map<String,Object> create(@AuthenticationPrincipal Jwt jwt, Authentication auth, @Valid @RequestBody WorkflowService.CreateWorkflow request) { return service.create(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @GetMapping("/workflows/{workflowId}/versions") public List<Map<String,Object>> versions(@PathVariable UUID workflowId, Authentication auth) { return service.versions(CurrentOrganization.require(auth), workflowId); }
  @PostMapping("/workflows/{workflowId}/versions") public Map<String,Object> createVersion(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID workflowId, @RequestBody WorkflowService.VersionRequest request) { return service.createVersion(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), workflowId, request); }
  @PostMapping("/workflow-versions/{versionId}/validate") public ValidationReport validate(@PathVariable UUID versionId, Authentication auth) { return service.validate(CurrentOrganization.require(auth), versionId); }
  @PostMapping("/workflow-versions/{versionId}/publish") public Map<String,Object> publish(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID versionId) { return service.publish(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), versionId); }
}

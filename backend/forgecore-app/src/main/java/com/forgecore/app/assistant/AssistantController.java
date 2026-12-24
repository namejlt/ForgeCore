package com.forgecore.app.assistant;

import com.forgecore.app.common.CurrentOrganization;
import com.forgecore.app.requirement.RequirementDetail;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/assistant")
public class AssistantController {
  private final AssistantService service;

  public AssistantController(AssistantService service) {
    this.service = service;
  }

  @GetMapping("/capabilities")
  @PreAuthorize("isAuthenticated()")
  public List<AssistantService.CapabilityView> capabilities() {
    return service.capabilities();
  }

  @GetMapping("/cli-models")
  @PreAuthorize("isAuthenticated()")
  public List<AssistantService.CliModelCatalogView> cliModels(Authentication auth) {
    return service.cliModels(CurrentOrganization.require(auth));
  }

  @GetMapping("/conversations")
  public List<Map<String,Object>> list(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestParam(required = false) UUID projectId) {
    return service.listConversations(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), CurrentOrganization.isAdmin(jwt), projectId);
  }

  @PostMapping("/conversations")
  @PreAuthorize("@projectAccess.can(authentication,#request.projectId())")
  public Map<String,Object> create(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody AssistantService.CreateConversation request) {
    return service.createConversation(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request);
  }

  @GetMapping("/conversations/{conversationId}")
  @PreAuthorize("@projectAccess.canConversation(authentication,#conversationId)")
  public Map<String,Object> get(@PathVariable UUID conversationId, Authentication auth) {
    return service.getConversation(CurrentOrganization.require(auth), conversationId);
  }

  @PatchMapping("/conversations/{conversationId}")
  @PreAuthorize("@projectAccess.canConversation(authentication,#conversationId)")
  public Map<String,Object> update(@PathVariable UUID conversationId, Authentication auth, @RequestBody AssistantService.UpdateConversation request) {
    return service.updateConversation(CurrentOrganization.require(auth), conversationId, request);
  }

  @DeleteMapping("/conversations/{conversationId}")
  @PreAuthorize("@projectAccess.canConversation(authentication,#conversationId)")
  public void delete(@PathVariable UUID conversationId, Authentication auth) {
    service.deleteConversation(CurrentOrganization.require(auth), conversationId);
  }

  @PostMapping("/conversations/{conversationId}/messages")
  @PreAuthorize("@projectAccess.canConversation(authentication,#conversationId)")
  public Map<String,Object> message(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID conversationId, @RequestBody AssistantService.SendMessage request) {
    return service.sendMessage(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), conversationId, request);
  }

  @PostMapping("/conversations/{conversationId}/create-task")
  @PreAuthorize("@projectAccess.canConversation(authentication,#conversationId)")
  public RequirementDetail createTask(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID conversationId, @RequestBody(required = false) AssistantService.CreateTask request) {
    return service.createTask(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), conversationId, request == null ? new AssistantService.CreateTask(null) : request);
  }

  @PostMapping("/conversations/{conversationId}/run")
  @PreAuthorize("@projectAccess.canConversation(authentication,#conversationId)")
  public Map<String,Object> run(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID conversationId, @RequestBody AssistantService.StartRun request) {
    return service.runFromConversation(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), conversationId, request);
  }
}

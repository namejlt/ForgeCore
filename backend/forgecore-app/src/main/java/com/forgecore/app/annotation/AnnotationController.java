package com.forgecore.app.annotation;
import com.forgecore.app.common.CurrentOrganization;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/annotations")
public class AnnotationController {
  private final AnnotationService service; public AnnotationController(AnnotationService service) { this.service = service; }
  @GetMapping @PreAuthorize("@projectAccess.can(authentication,#projectId)") public List<AnnotationService.AnnotationView> list(@RequestParam UUID projectId, @RequestParam String entityType, @RequestParam UUID entityId, Authentication auth) { return service.list(CurrentOrganization.require(auth), projectId, entityType, entityId); }
  @PostMapping @PreAuthorize("@projectAccess.can(authentication,#projectId)") public AnnotationService.AnnotationView create(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestParam UUID projectId, @RequestBody AnnotationService.CreateAnnotation request) { return service.create(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), projectId, request); }
}

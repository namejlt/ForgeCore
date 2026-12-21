package com.forgecore.app.catalog;
import com.forgecore.app.common.CurrentOrganization;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1")
public class CatalogController {
  private final CatalogService service; public CatalogController(CatalogService service) { this.service = service; }
  @GetMapping("/models/providers") public List<CatalogService.ProviderView> providers(Authentication auth) { return service.providers(CurrentOrganization.require(auth)); }
  @PostMapping("/models/providers") @PreAuthorize("hasRole('ADMIN')") public CatalogService.ProviderView createProvider(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody CatalogService.ProviderRequest request) { return service.createProvider(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @GetMapping("/models/providers/{providerId}/health") public CatalogService.HealthView providerHealth(@PathVariable UUID providerId, Authentication auth) { return service.providerHealth(CurrentOrganization.require(auth), providerId); }
  @GetMapping("/models/configs") public List<CatalogService.ModelView> models(Authentication auth) { return service.models(CurrentOrganization.require(auth)); }
  @PostMapping("/models/configs") @PreAuthorize("hasRole('ADMIN')") public CatalogService.ModelView createModel(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody CatalogService.ModelRequest request) { return service.createModel(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
  @GetMapping("/tools") public List<CatalogService.ToolView> tools(Authentication auth) { return service.tools(CurrentOrganization.require(auth)); }
  @PostMapping("/tools") @PreAuthorize("hasRole('ADMIN')") public CatalogService.ToolView createTool(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestBody CatalogService.ToolRequest request) { return service.createTool(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request); }
}

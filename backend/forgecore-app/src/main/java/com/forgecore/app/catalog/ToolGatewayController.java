package com.forgecore.app.catalog;
import com.forgecore.app.common.CurrentOrganization;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/tools")
public class ToolGatewayController {
  private final ToolGatewayService gateway; public ToolGatewayController(ToolGatewayService gateway) { this.gateway = gateway; }
  @PostMapping("/{toolCode}/authorize") @PreAuthorize("@projectAccess.can(authentication,#request.projectId())") public ToolGatewayService.ToolAuthorization authorize(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable String toolCode, @RequestBody AuthorizeTool request) { return gateway.authorize(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request.projectId(), request.agentVersionId(), toolCode, request.action()); }
  public record AuthorizeTool(UUID projectId, UUID agentVersionId, String action) {}
}

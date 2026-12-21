package com.forgecore.app.gitlab;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/webhooks/gitlab")
public class GitLabWebhookController {
  private final GitLabWebhookService service; public GitLabWebhookController(GitLabWebhookService service) { this.service = service; }
  @PostMapping public ResponseEntity<WebhookResult> receive(@RequestHeader("X-Gitlab-Token") String token, @RequestHeader(value = "X-Gitlab-Event", required = false) String eventType, @RequestHeader(value = "X-Gitlab-Event-UUID", required = false) String eventUuid, @RequestBody String body) { return ResponseEntity.accepted().body(service.receive(token, eventType, eventUuid, body)); }
}

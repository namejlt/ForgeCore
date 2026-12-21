package com.forgecore.app.artifact;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.forgecore.app.common.CurrentOrganization;
import com.forgecore.app.security.MultipartIdempotencyService;
import com.forgecore.domain.DomainValidationException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
@RestController @RequestMapping("/api/v1/artifacts")
public class ArtifactController {
  private static final TypeReference<Map<String,Object>> MAP = new TypeReference<>() {};
  private final ArtifactService service; private final ArtifactDiffService diff; private final ObjectMapper json; private final MultipartIdempotencyService idempotency;
  public ArtifactController(ArtifactService service, ArtifactDiffService diff, ObjectMapper json, MultipartIdempotencyService idempotency) { this.service = service; this.diff = diff; this.json = json; this.idempotency = idempotency; }
  @GetMapping @PreAuthorize("@projectAccess.isAdmin(authentication) or (#projectId != null and @projectAccess.can(authentication,#projectId))") public List<ArtifactView> list(@RequestParam(required = false) UUID projectId, @RequestParam(required = false) String artifactKey, @RequestParam(required = false) String artifactType, Authentication auth) { return service.list(CurrentOrganization.require(auth), projectId, artifactKey, artifactType); }
  @GetMapping("/{artifactId}") @PreAuthorize("@projectAccess.canArtifact(authentication,#artifactId)") public ArtifactView get(@PathVariable UUID artifactId, Authentication auth) { return service.get(CurrentOrganization.require(auth), artifactId); }
  @GetMapping("/{artifactId}/versions") @PreAuthorize("@projectAccess.canArtifact(authentication,#artifactId)") public List<ArtifactView> versions(@PathVariable UUID artifactId, Authentication auth) { return service.versions(CurrentOrganization.require(auth), artifactId); }
  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE) @PreAuthorize("@projectAccess.can(authentication,#projectId)") public ArtifactView upload(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey, @RequestParam UUID projectId, @RequestParam(required = false) UUID requirementId, @RequestParam(required = false) UUID runId, @RequestParam(required = false) UUID taskId, @RequestParam String artifactType, @RequestParam String artifactKey, @RequestParam String name, @RequestParam(defaultValue = "application/octet-stream") String contentType, @RequestParam(required = false) String metadata, @RequestParam(required = false) String sourceNodeKey, @RequestPart MultipartFile file) {
    byte[] bytes; try { bytes = file.getBytes(); } catch (IOException ex) { throw new DomainValidationException("Invalid upload: " + ex.getMessage()); }
    Map<String,Object> meta; try { meta = metadata == null || metadata.isBlank() ? Map.of() : json.readValue(metadata, MAP); } catch (Exception ex) { throw new DomainValidationException("Invalid artifact metadata JSON"); }
    UUID org = CurrentOrganization.require(auth); UUID user = UUID.fromString(jwt.getSubject());
    String hash = MultipartIdempotencyService.sha256((projectId + "|" + requirementId + "|" + runId + "|" + taskId + "|" + artifactType + "|" + artifactKey + "|" + name + "|" + contentType + "|" + metadata + "|" + sourceNodeKey + "|" + file.getOriginalFilename()).getBytes(StandardCharsets.UTF_8)) + ":" + MultipartIdempotencyService.sha256(bytes);
    return idempotency.execute(org, user, "POST:/api/v1/artifacts", idempotencyKey, hash, ArtifactView.class, () -> service.create(org, user, projectId, requirementId, runId, taskId, artifactType, artifactKey, name, contentType, bytes, meta, sourceNodeKey));
  }
  @GetMapping("/{artifactId}/download-url") @PreAuthorize("@projectAccess.canArtifact(authentication,#artifactId)") public Map<String,String> downloadUrl(@PathVariable UUID artifactId, Authentication auth) { return Map.of("url", service.downloadUrl(CurrentOrganization.require(auth), artifactId), "expiresInSeconds", "300"); }
  @GetMapping("/{artifactId}/content") @PreAuthorize("@projectAccess.canArtifact(authentication,#artifactId)") public ResponseEntity<byte[]> content(@PathVariable UUID artifactId, Authentication auth) { ArtifactContent content = service.content(CurrentOrganization.require(auth), artifactId); return ResponseEntity.ok().contentType(MediaType.parseMediaType(content.contentType() == null ? MediaType.APPLICATION_OCTET_STREAM_VALUE : content.contentType())).header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(content.name()).build().toString()).body(content.bytes()); }
  @GetMapping("/{artifactId}/diff/{otherId}") @PreAuthorize("@projectAccess.canArtifact(authentication,#artifactId) and @projectAccess.canArtifact(authentication,#otherId)") public ArtifactDiff diff(@PathVariable UUID artifactId, @PathVariable UUID otherId, Authentication auth) { UUID org = CurrentOrganization.require(auth); ArtifactContent left = service.content(org, artifactId), right = service.content(org, otherId); return diff.diff(artifactId.toString(), otherId.toString(), right.contentType(), left.bytes(), right.bytes()); }
}

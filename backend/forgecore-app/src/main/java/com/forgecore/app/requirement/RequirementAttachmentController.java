package com.forgecore.app.requirement;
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
@RestController @RequestMapping("/api/v1/requirements/{requirementId}/attachments")
public class RequirementAttachmentController {
  private final RequirementAttachmentService service; private final MultipartIdempotencyService idempotency;
  public RequirementAttachmentController(RequirementAttachmentService service, MultipartIdempotencyService idempotency) { this.service = service; this.idempotency = idempotency; }
  @GetMapping @PreAuthorize("@projectAccess.canRequirement(authentication,#requirementId)") public List<RequirementAttachmentService.AttachmentView> list(@PathVariable UUID requirementId, Authentication auth) { return service.list(CurrentOrganization.require(auth), requirementId); }
  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE) @PreAuthorize("@projectAccess.canRequirement(authentication,#requirementId)") public RequirementAttachmentService.AttachmentView upload(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID requirementId, @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestParam(defaultValue = "application/octet-stream") String contentType, @RequestPart MultipartFile file) {
    byte[] bytes; try { bytes = file.getBytes(); } catch (IOException ex) { throw new DomainValidationException("Cannot read uploaded attachment"); }
    UUID org = CurrentOrganization.require(auth); UUID user = UUID.fromString(jwt.getSubject()); String filename = file.getOriginalFilename(); String hash = MultipartIdempotencyService.sha256((requirementId + "|" + filename + "|" + contentType).getBytes(StandardCharsets.UTF_8)) + ":" + MultipartIdempotencyService.sha256(bytes);
    return idempotency.execute(org, user, "POST:/api/v1/requirements/" + requirementId + "/attachments", key, hash, RequirementAttachmentService.AttachmentView.class, () -> service.upload(org, user, requirementId, filename, contentType, bytes));
  }
  @GetMapping("/{attachmentId}/content") @PreAuthorize("@projectAccess.canRequirement(authentication,#requirementId)") public ResponseEntity<byte[]> content(@PathVariable UUID requirementId, @PathVariable UUID attachmentId, Authentication auth) { RequirementAttachmentService.AttachmentContent content = service.content(CurrentOrganization.require(auth), requirementId, attachmentId); return ResponseEntity.ok().contentType(MediaType.parseMediaType(content.contentType())).header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(content.filename()).build().toString()).body(content.bytes()); }
  @DeleteMapping("/{attachmentId}") @PreAuthorize("@projectAccess.canRequirement(authentication,#requirementId)") public void delete(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID requirementId, @PathVariable UUID attachmentId) { service.delete(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), requirementId, attachmentId); }
}

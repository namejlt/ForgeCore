package com.forgecore.app.knowledge;
import com.forgecore.app.common.CurrentOrganization;
import com.forgecore.app.security.MultipartIdempotencyService;
import com.forgecore.domain.DomainValidationException;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
@RestController @RequestMapping("/api/v1/knowledge")
public class KnowledgeController {
  private final KnowledgeService service; private final MultipartIdempotencyService idempotency;
  public KnowledgeController(KnowledgeService service, MultipartIdempotencyService idempotency) { this.service = service; this.idempotency = idempotency; }
  @GetMapping("/documents") @PreAuthorize("@projectAccess.isAdmin(authentication) or (#projectId != null and @projectAccess.can(authentication,#projectId))") public List<KnowledgeDocumentView> list(@RequestParam(required = false) UUID projectId, Authentication auth) { return service.list(CurrentOrganization.require(auth), projectId); }
  @PostMapping("/documents") @PreAuthorize("@projectAccess.isAdmin(authentication) or (#request.projectId() != null and @projectAccess.can(authentication,#request.projectId()))") public KnowledgeDocumentView register(@AuthenticationPrincipal Jwt jwt, Authentication auth, @Valid @RequestBody RegisterRequest request) { return service.register(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), request.projectId(), request.title(), request.sourceType() == null ? "manual" : request.sourceType(), request.sourceUri(), request.content(), request.accessScope(), request.validUntil(), request.metadata(), request.filename()); }
  @PostMapping(value = "/documents/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE) @PreAuthorize("@projectAccess.isAdmin(authentication) or (#projectId != null and @projectAccess.can(authentication,#projectId))") public KnowledgeDocumentView upload(@AuthenticationPrincipal Jwt jwt, Authentication auth, @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey, @RequestParam String title, @RequestParam(required = false) UUID projectId, @RequestParam(required = false) String sourceUri, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant validUntil, @RequestPart MultipartFile file) {
    byte[] bytes; try { bytes = file.getBytes(); } catch (IOException ex) { throw new DomainValidationException("Cannot read uploaded document"); }
    UUID org = CurrentOrganization.require(auth); UUID user = UUID.fromString(jwt.getSubject()); String hash = MultipartIdempotencyService.sha256((title + "|" + projectId + "|" + sourceUri + "|" + validUntil + "|" + file.getOriginalFilename()).getBytes(StandardCharsets.UTF_8)) + ":" + MultipartIdempotencyService.sha256(bytes);
    return idempotency.execute(org, user, "POST:/api/v1/knowledge/documents/upload", idempotencyKey, hash, KnowledgeDocumentView.class, () -> service.register(org, user, projectId, title, "upload", sourceUri, new String(bytes, StandardCharsets.UTF_8), Map.of(), validUntil, Map.of("originalFilename", file.getOriginalFilename()), file.getOriginalFilename()));
  }
  @PostMapping("/documents/{documentId}/expire") @PreAuthorize("@projectAccess.canDocument(authentication,#documentId)") public KnowledgeDocumentView expire(@AuthenticationPrincipal Jwt jwt, Authentication auth, @PathVariable UUID documentId) { return service.expire(CurrentOrganization.require(auth), UUID.fromString(jwt.getSubject()), documentId); }
  @GetMapping("/documents/{documentId}/content") @PreAuthorize("@projectAccess.canDocument(authentication,#documentId)") public ResponseEntity<byte[]> content(@PathVariable UUID documentId, Authentication auth) { KnowledgeService.DocumentContent content = service.content(CurrentOrganization.require(auth), documentId); return ResponseEntity.ok().contentType(MediaType.parseMediaType(content.contentType())).header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(content.title()).build().toString()).body(content.bytes()); }
  @PostMapping("/documents/{documentId}/reindex") @PreAuthorize("@projectAccess.canDocument(authentication,#documentId)") public KnowledgeDocumentView reindex(@PathVariable UUID documentId, Authentication auth) { return service.reindex(CurrentOrganization.require(auth), documentId); }
  @PostMapping("/search") @PreAuthorize("@projectAccess.can(authentication,#request.projectId())") public KnowledgeSearchResponse search(@AuthenticationPrincipal Jwt jwt, @RequestBody SearchRequest request, Authentication auth) { return service.search(CurrentOrganization.require(auth), request.projectId(), request.query(), request.limit() == null ? 8 : request.limit(), request.embedding(), request.embeddingModel(), UUID.fromString(jwt.getSubject()), CurrentOrganization.isAdmin(jwt)); }
  public record RegisterRequest(UUID projectId, String title, String sourceType, String sourceUri, String content, Map<String,Object> accessScope, Instant validUntil, Map<String,Object> metadata, String filename) {}
  public record SearchRequest(UUID projectId, String query, Integer limit, String embedding, String embeddingModel) {}
}

package com.forgecore.app.common;
import com.forgecore.domain.DomainValidationException;
import com.forgecore.app.security.IdempotencyConflictException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
@RestControllerAdvice
public class DomainValidationExceptionHandler {
  private static final Logger log = LoggerFactory.getLogger(DomainValidationExceptionHandler.class);
  @ExceptionHandler(DomainValidationException.class)
  public ResponseEntity<Map<String,Object>> domain(DomainValidationException ex) { return problem(HttpStatus.UNPROCESSABLE_ENTITY, "SCHEMA_VALIDATION_FAILED", ex.getMessage()); }
  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<Map<String,Object>> illegal(IllegalArgumentException ex) { return problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", ex.getMessage()); }
  @ExceptionHandler(IdempotencyConflictException.class)
  public ResponseEntity<Map<String,Object>> idempotency(IdempotencyConflictException ex) { return problem(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", ex.getMessage()); }
  @ExceptionHandler(BadCredentialsException.class)
  public ResponseEntity<Map<String,Object>> unauthorized(BadCredentialsException ex) { return problem(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", ex.getMessage()); }
  @ExceptionHandler(AccessDeniedException.class)
  public ResponseEntity<Map<String,Object>> forbidden(AccessDeniedException ex) { return problem(HttpStatus.FORBIDDEN, "PERMISSION_DENIED", "Insufficient permission"); }
  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<Map<String,Object>> invalid(MethodArgumentNotValidException ex) { return problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", ex.getBindingResult().toString()); }
  @ExceptionHandler(Exception.class)
  public ResponseEntity<Map<String,Object>> generic(Exception ex) { log.error("Unhandled API exception", ex); return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Unexpected server error"); }
  private ResponseEntity<Map<String,Object>> problem(HttpStatus status, String code, String detail) { return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(Map.of("title", status.getReasonPhrase(), "status", status.value(), "code", code, "detail", detail == null ? "" : detail)); }
}

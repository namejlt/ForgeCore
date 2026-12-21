package com.forgecore.app.security;
public class IdempotencyConflictException extends RuntimeException {
  public IdempotencyConflictException(String message) { super(message); }
}

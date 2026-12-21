package com.forgecore.app.secret;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.stereotype.Component;
@Component
public class ConfiguredSecretResolver implements SecretResolver {
  @Override public String resolve(String secretRef) {
    if (secretRef == null || secretRef.isBlank()) throw new IllegalArgumentException("secretRef is required");
    try {
      if (secretRef.startsWith("env:")) { String name = secretRef.substring(4); String value = System.getenv(name); if (value == null || value.isBlank()) throw new IllegalArgumentException("Secret environment variable is not configured: " + name); return value; }
      if (secretRef.startsWith("file:")) { Path file = Path.of(secretRef.substring(5)); if (!Files.isRegularFile(file)) throw new IllegalArgumentException("Secret file not found: " + file); return Files.readString(file, StandardCharsets.UTF_8).trim(); }
      throw new IllegalArgumentException("Unsupported secretRef scheme; use env: or file:");
    } catch (IllegalArgumentException ex) { throw ex; } catch (Exception ex) { throw new IllegalArgumentException("Cannot resolve secretRef", ex); }
  }
}

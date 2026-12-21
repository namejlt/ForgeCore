package com.forgecore.app.storage;
import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
@Component
@ConditionalOnProperty(name="forgecore.object-storage.type", havingValue="filesystem", matchIfMissing=true)
public class FilesystemObjectStorage implements ObjectStorage {
  private final Path root;
  public FilesystemObjectStorage(@Value("${forgecore.object-storage.filesystem-root:./.forgecore-data/artifacts}") String root) { this.root = Path.of(root).toAbsolutePath().normalize(); }
  @Override public StoredObject put(String relativeKey, byte[] content, String contentType) {
    try {
      Path target = resolve(relativeKey); Files.createDirectories(target.getParent()); Files.write(target, content);
      return new StoredObject("fs://" + root.relativize(target).toString().replace('\\', '/'), sha256(content), content.length);
    } catch (IOException ex) { throw new IllegalStateException("Cannot store artifact", ex); }
  }
  @Override public byte[] get(String storageUri) {
    try { return Files.readAllBytes(resolve(keyOf(storageUri))); } catch (IOException ex) { throw new IllegalArgumentException("Artifact content not found", ex); }
  }
  @Override public String signedGetUrl(String storageUri, Duration ttl) { return "/api/v1/artifacts/content?storageUri=" + java.net.URLEncoder.encode(storageUri, java.nio.charset.StandardCharsets.UTF_8); }
  @Override public void delete(String storageUri) { try { Files.deleteIfExists(resolve(keyOf(storageUri))); } catch (IOException ex) { throw new IllegalStateException("Cannot delete artifact", ex); } }
  private Path resolve(String key) {
    if (key == null || key.isBlank()) throw new IllegalArgumentException("Object key is required");
    Path path = root.resolve(key).normalize(); if (!path.startsWith(root)) throw new IllegalArgumentException("Object key escapes storage root"); return path;
  }
  private static String keyOf(String uri) { if (uri == null || !uri.startsWith("fs://")) throw new IllegalArgumentException("Unsupported local object URI"); return uri.substring(5); }
  private static String sha256(byte[] content) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)); } catch (Exception ex) { throw new IllegalStateException(ex); } }
}

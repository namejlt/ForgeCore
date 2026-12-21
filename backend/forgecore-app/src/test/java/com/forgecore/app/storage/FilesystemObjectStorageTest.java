package com.forgecore.app.storage;
import static org.assertj.core.api.Assertions.*;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
class FilesystemObjectStorageTest {
  @TempDir Path root;
  @Test void storesReadsAndSignsObjects() {
    var storage = new FilesystemObjectStorage(root.toString()); var stored = storage.put("org/o/p/a.txt", "hello".getBytes(), "text/plain");
    assertThat(storage.get(stored.storageUri())).isEqualTo("hello".getBytes()); assertThat(stored.checksum()).hasSize(64); assertThat(storage.signedGetUrl(stored.storageUri(), Duration.ofMinutes(1))).startsWith("/api/v1/artifacts/content");
  }
  @Test void rejectsTraversalKeys() { var storage = new FilesystemObjectStorage(root.toString()); assertThatThrownBy(() -> storage.put("../escape.txt", "x".getBytes(), "text/plain")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("escapes"); }
}

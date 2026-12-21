package com.forgecore.app.storage;
import java.time.Duration;
public interface ObjectStorage {
  StoredObject put(String relativeKey, byte[] content, String contentType);
  byte[] get(String storageUri);
  String signedGetUrl(String storageUri, Duration ttl);
  void delete(String storageUri);
}

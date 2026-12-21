package com.forgecore.app.storage;
import io.minio.*;
import io.minio.http.Method;
import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
@Component
@ConditionalOnProperty(name="forgecore.object-storage.type", havingValue="s3")
public class S3ObjectStorage implements ObjectStorage {
  private final MinioClient client; private final String bucket;
  public S3ObjectStorage(@Value("${forgecore.object-storage.endpoint:http://localhost:9000}") String endpoint, @Value("${forgecore.object-storage.access-key:}") String accessKey, @Value("${forgecore.object-storage.secret-key:}") String secretKey, @Value("${forgecore.object-storage.bucket:forgecore-artifacts}") String bucket) { if (accessKey == null || accessKey.isBlank() || secretKey == null || secretKey.isBlank()) throw new IllegalStateException("S3 credentials must be provided through Secret Manager"); this.client = MinioClient.builder().endpoint(endpoint).credentials(accessKey, secretKey).build(); this.bucket = bucket; }
  @Override public StoredObject put(String relativeKey, byte[] content, String contentType) {
    try {
      if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
      client.putObject(PutObjectArgs.builder().bucket(bucket).object(relativeKey).stream(new ByteArrayInputStream(content), content.length, -1).contentType(contentType == null ? "application/octet-stream" : contentType).build());
      return new StoredObject("s3://" + bucket + "/" + relativeKey, sha256(content), content.length);
    } catch (Exception ex) { throw new IllegalStateException("Cannot upload object to S3-compatible storage", ex); }
  }
  @Override public byte[] get(String storageUri) { try { return client.getObject(GetObjectArgs.builder().bucket(bucket).object(keyOf(storageUri)).build()).readAllBytes(); } catch (Exception ex) { throw new IllegalArgumentException("Artifact content not found", ex); } }
  @Override public String signedGetUrl(String storageUri, Duration ttl) { try { return client.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder().method(Method.GET).bucket(bucket).object(keyOf(storageUri)).expiry((int) Math.min(ttl.toSeconds(), 604800), TimeUnit.SECONDS).build()); } catch (Exception ex) { throw new IllegalStateException("Cannot sign object URL", ex); } }
  @Override public void delete(String storageUri) { try { client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(keyOf(storageUri)).build()); } catch (Exception ex) { throw new IllegalStateException("Cannot delete object", ex); } }
  private static String keyOf(String uri) { String prefix = "s3://"; if (uri == null || !uri.startsWith(prefix)) throw new IllegalArgumentException("Unsupported S3 object URI"); int slash = uri.indexOf('/', prefix.length()); if (slash < 0) throw new IllegalArgumentException("Missing S3 object key"); return uri.substring(slash + 1); }
  private static String sha256(byte[] content) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)); } catch (Exception ex) { throw new IllegalStateException(ex); } }
}

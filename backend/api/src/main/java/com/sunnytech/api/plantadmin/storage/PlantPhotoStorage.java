package com.sunnytech.api.plantadmin.storage;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@Component
public class PlantPhotoStorage {
  private static final Pattern KEY =
      Pattern.compile("plant-photos/[1-9][0-9]*/[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}[.]jpg");
  private final String bucket;
  private final String region;
  private final String prefix;
  private S3Client client;

  @Autowired
  public PlantPhotoStorage(
      @Value("${PLANT_PHOTO_S3_BUCKET:}") String bucket,
      @Value("${PLANT_PHOTO_S3_REGION:}") String region) {
    this(bucket, region, null);
  }

  PlantPhotoStorage(String bucket, String region, S3Client client) {
    this.bucket = bucket.trim();
    this.region = region.trim();
    this.client = client;
    prefix = "https://" + this.bucket + ".s3." + this.region + ".amazonaws.com/";
  }

  // Production overrides the JVM trust store for RDS and AI. Only S3 uses the JDK public roots.
  static TrustManager[] publicRoots(Path cacerts) {
    try {
      KeyStore store = KeyStore.getInstance(cacerts.toFile(), (char[]) null);
      if (store.size() == 0) throw new IllegalStateException("Empty JDK trust store for S3");
      TrustManagerFactory factory =
          TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      factory.init(store);
      return factory.getTrustManagers();
    } catch (GeneralSecurityException | IOException | IllegalArgumentException e) {
      throw new IllegalStateException("Cannot load JDK trust store for S3", e);
    }
  }

  synchronized S3Client client() {
    if (bucket.isEmpty() || region.isEmpty()) {
      throw new IllegalStateException("Plant photo storage is not configured");
    }
    if (client == null) {
      TrustManager[] roots =
          publicRoots(Path.of(System.getProperty("java.home"), "lib", "security", "cacerts"));
      client =
          S3Client.builder()
              .region(Region.of(region))
              .httpClientBuilder(
                  ApacheHttpClient.builder().tlsTrustManagersProvider(() -> roots.clone()))
              .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofSeconds(20)))
              .build();
    }
    return client;
  }

  public String upload(long plantId, byte[] jpeg) {
    if (plantId <= 0) throw new IllegalArgumentException("Invalid plant ID");
    String key = "plant-photos/" + plantId + "/" + UUID.randomUUID() + ".jpg";
    client()
        .putObject(
            PutObjectRequest.builder().bucket(bucket).key(key).contentType("image/jpeg").build(),
            RequestBody.fromBytes(jpeg));
    return prefix + key;
  }

  public byte[] read(String url) {
    var request = GetObjectRequest.builder().bucket(bucket).key(key(url)).build();
    return client().getObjectAsBytes(request).asByteArray();
  }

  public void delete(String url) {
    var request = DeleteObjectRequest.builder().bucket(bucket).key(key(url)).build();
    client().deleteObject(request);
  }

  private String key(String url) {
    if (!url.startsWith(prefix) || !KEY.matcher(url.substring(prefix.length())).matches()) {
      throw new IllegalArgumentException("Invalid plant photo URL");
    }
    return url.substring(prefix.length());
  }

  @PreDestroy
  synchronized void close() {
    if (client != null) client.close();
  }
}

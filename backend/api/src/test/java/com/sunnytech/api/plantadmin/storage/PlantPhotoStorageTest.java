package com.sunnytech.api.plantadmin.storage;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.Path;
import java.security.KeyStore;
import javax.net.ssl.X509TrustManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.mockito.AdditionalAnswers;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.TlsTrustManagersProvider;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

class PlantPhotoStorageTest {
  private final S3Client s3 = mock(S3Client.class);
  private final PlantPhotoStorage storage = new PlantPhotoStorage("demo", "ap-southeast-2", s3);
  private static final String PREFIX = "https://demo.s3.ap-southeast-2.amazonaws.com/";

  @Test
  @ResourceLock(Resources.SYSTEM_PROPERTIES)
  void s3UsesJdkRootsWithoutChangingTheApplicationTrustStore(@TempDir Path dir) throws Exception {
    Path custom = dir.resolve("private.p12");
    KeyStore empty = KeyStore.getInstance("PKCS12");
    empty.load(null, null);
    try (var out = java.nio.file.Files.newOutputStream(custom)) {
      empty.store(out, new char[0]);
    }
    var photos = new PlantPhotoStorage("demo", "ap-southeast-2");
    var builder =
        mock(
            ApacheHttpClient.Builder.class,
            AdditionalAnswers.delegatesTo(ApacheHttpClient.builder()));
    String property = "javax.net.ssl.trustStore";
    String old = System.setProperty(property, custom.toString());
    try (var apache = mockStatic(ApacheHttpClient.class, CALLS_REAL_METHODS)) {
      apache.when(ApacheHttpClient::builder).thenReturn(builder);
      assertThat(photos.client()).isNotNull();
      var provider = ArgumentCaptor.forClass(TlsTrustManagersProvider.class);
      verify(builder).tlsTrustManagersProvider(provider.capture());
      var managers = provider.getValue().trustManagers();
      var trust = (X509TrustManager) managers[0];
      assertThat(trust.getAcceptedIssuers()).isNotEmpty();
      assertThat(System.getProperty(property)).isEqualTo(custom.toString());
      assertThatIllegalStateException().isThrownBy(() -> PlantPhotoStorage.publicRoots(custom));
      assertThatIllegalStateException()
          .isThrownBy(() -> PlantPhotoStorage.publicRoots(dir.resolve("missing")));
    } finally {
      if (old == null) System.clearProperty(property);
      else System.setProperty(property, old);
      photos.close();
    }
  }

  @Test
  void privateObjectRoundTrip() throws Exception {
    byte[] bytes = {1, 2, 3};
    String url = storage.upload(42, bytes);
    assertThat(url).startsWith(PREFIX + "plant-photos/42/").endsWith(".jpg").doesNotContain("?");
    var request = ArgumentCaptor.forClass(PutObjectRequest.class);
    var body = ArgumentCaptor.forClass(RequestBody.class);
    verify(s3).putObject(request.capture(), body.capture());
    var put = request.getValue();
    assertThat(put.bucket()).isEqualTo("demo");
    assertThat(put.contentType()).isEqualTo("image/jpeg");
    assertThat(put.acl()).isNull();
    assertThat(put.key()).isEqualTo(url.substring(PREFIX.length()));
    try (var in = body.getValue().contentStreamProvider().newStream()) {
      assertThat(in.readAllBytes()).containsExactly(bytes);
    }
    when(s3.getObjectAsBytes(GetObjectRequest.builder().bucket("demo").key(put.key()).build()))
        .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), bytes));
    assertThat(storage.read(url)).containsExactly(bytes);
    assertThat(storage.upload(42, bytes)).isNotEqualTo(url);
    storage.delete(url);
    verify(s3).deleteObject(DeleteObjectRequest.builder().bucket("demo").key(put.key()).build());
  }

  @Test
  void rejectsUntrustedUrlsBeforeContactingS3() {
    String path = "plant-photos/1/12345678-1234-1234-1234-123456789abc.jpg";
    for (String url :
        new String[] {
          "https://other.example/" + path,
          PREFIX + "../" + path,
          PREFIX + path + "?signature=123",
          PREFIX + "unrelated.jpg"
        }) {
      assertThatIllegalArgumentException().isThrownBy(() -> storage.read(url));
      assertThatIllegalArgumentException().isThrownBy(() -> storage.delete(url));
    }
    verifyNoInteractions(s3);
  }

  @Test
  void disabledUntilConfigured() {
    var unconfigured = new PlantPhotoStorage("", "");
    assertThatIllegalStateException().isThrownBy(() -> unconfigured.upload(1, new byte[] {1}));
  }
}

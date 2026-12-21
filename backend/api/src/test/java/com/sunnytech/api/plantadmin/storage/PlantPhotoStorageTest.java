package com.sunnytech.api.plantadmin.storage;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

class PlantPhotoStorageTest {
  private final S3Client s3 = mock(S3Client.class);
  private final PlantPhotoStorage storage = new PlantPhotoStorage("demo", "ap-southeast-2", s3);
  private static final String PREFIX = "https://demo.s3.ap-southeast-2.amazonaws.com/";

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

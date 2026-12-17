package com.sunnytech.batch;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class KoenSolarClientTest {
  @Test
  void encodesPortalKeyExactlyOnce() {
    for (String key : new String[] {"a+b/=", "a%2Bb%2F%3D", " a+b%2f%3d "}) {
      assertEquals(
          "startD=20241201&endD=20241201&page=2&size=100&serviceKey=a%2Bb%2F%3D",
          KoenSolarClient.requestUri("20241201", 2, key).getRawQuery());
    }
  }

  @Test
  void distinguishesMissingFromZeroAndConvertsMwh() throws IOException {
    var row = new ObjectMapper().createObjectNode();
    for (int i = 1; i <= 24; i++) row.put(String.format(Locale.ROOT, "qhorGen%02d", i), 0);
    row.putNull("qhorGen02");
    row.put("qhorGen24", new BigDecimal("0.123"));
    var values = KoenSolarClient.hourly(row, BigDecimal.valueOf(1000));
    assertEquals(24, values.size());
    assertEquals(0, values.get(0).signum());
    assertNull(values.get(1));
    assertEquals(0, values.get(23).compareTo(BigDecimal.valueOf(123)));
    row.remove("qhorGen01");
    assertThrows(IOException.class, () -> KoenSolarClient.hourly(row, BigDecimal.ONE));
  }
}

package com.sunnytech.batch;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class KpxMarketTest {
  private final LocalDate day = LocalDate.of(2024, 11, 5);
  private final String json =
      """
{"response":{"header":{"resultCode":"00"},"body":{"totalCount":"1","items":{"item":[
{"bzDd":"20241105","landTrdRecValue":147509,"jejuTrdRecValue":608,"landAvgPrc":74866.0,"jejuAvgPrc":66049.0,"totRecValue":148117.0,"totCnt":4277.0}
]}}}}
""";

  @Test
  void keyIsEncodedOnce() {
    assertEquals("a%2Bb%2F%3D", KpxRecClient.encodedKey("a+b/="));
    assertEquals("a%2Bb%2F%3D", KpxRecClient.encodedKey("a%2Bb%2F%3D"));
  }

  @Test
  void nationalWeightedPrice() throws Exception {
    var price = KpxRecClient.parse(json, day);
    assertEquals(148117, price.volume());
    assertEquals("74829.807422511", price.average().toPlainString());
    assertThrows(IOException.class, () -> KpxRecClient.parse(json, day.plusDays(1)));
    assertThrows(
        IllegalArgumentException.class,
        () -> KpxRecClient.parse(json.replace("148117", "148118"), day));
  }

  @Test
  void noTradesAndAuthorizationAreDistinct() throws Exception {
    assertNull(
        KpxRecClient.parse(
            """
{"response":{"header":{"resultCode":"00"},"body":{"totalCount":"0","items":{"item":[]}}}}
""",
            day));
    assertThrows(
        KpxRecClient.KeyRejected.class,
        () -> KpxRecClient.parse("{\"header\":{\"resultCode\":\"30\"}}", day));
  }

  @Test
  void hourlyGridExcludesSummaries() throws Exception {
    var rows = new ImportJob.Rows(new ImportJob(1, ImportJob.Source.SMP, day, day.plusDays(1), ""));
    StringBuilder grid = new StringBuilder();
    for (int i = 1; i <= 27; i++) grid.append("c" + i + " = textFormmat(\"" + i + "\",count);\n");
    grid.append("gridData.push({\"Date\":\"2024/11/05\",");
    KpxSmpClient.parse(grid.toString(), "JEJU", day, day, rows);
    var data = rows.validated();
    assertEquals(24, data.size());
    assertEquals(
        1, data.get(new ImportJob.Key("JEJU", day.atStartOfDay())).price().intValueExact());
    assertEquals(
        24, data.get(new ImportJob.Key("JEJU", day.atTime(23, 0))).price().intValueExact());
    assertThrows(
        IOException.class,
        () ->
            KpxSmpClient.parse(
                grid.toString().replace("c24 =", "missing ="), "MAINLAND", day, day, rows));
  }
}

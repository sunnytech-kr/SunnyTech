package com.sunnytech.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/** data.go.kr 15099762. One aggregate per trading day, using executed REC quantities. */
final class KpxRecClient {
  private static final String ENDPOINT =
      "https://apis.data.go.kr/B552115/RecMarketInfo2/getRecMarketInfo2";
  private static final DateTimeFormatter BASIC = DateTimeFormatter.BASIC_ISO_DATE;
  private static final ObjectMapper JSON = new ObjectMapper();
  private final HttpClient client =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

  static final class KeyRejected extends IOException {}

  record Price(BigDecimal average, long volume) {}

  static String encodedKey(String key) {
    String raw =
        java.net.URLDecoder.decode(key.strip().replace("+", "%2B"), StandardCharsets.UTF_8);
    return URLEncoder.encode(raw, StandardCharsets.UTF_8);
  }

  boolean read(ImportJob job, ImportJob.Rows output, String key)
      throws IOException, InterruptedException {
    boolean found = false;
    if (key.isBlank()) throw new KeyRejected();
    for (LocalDate day = job.from(); day.isBefore(job.to()); day = day.plusDays(1)) {
      // Query dates explicitly rather than assuming an unchanging weekday/holiday schedule.
      var url =
          ENDPOINT
              + "?pageNo=1&numOfRows=30&dataType=json&bzDd="
              + BASIC.format(day)
              + "&serviceKey="
              + encodedKey(key);
      var request =
          HttpRequest.newBuilder(URI.create(url))
              .timeout(Duration.ofSeconds(30))
              .header("Accept", "application/json")
              .GET()
              .build();
      Thread.sleep(500);
      var response =
          client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      if (response.statusCode() == 401 || response.statusCode() == 403) throw new KeyRejected();
      if (response.statusCode() != 200) throw new IOException("REC source unavailable");
      Price price = parse(response.body(), day);
      if (price == null) continue;
      found = true;
      output.add("NATIONAL", day.atStartOfDay(), price.average(), price.volume());
    }
    return found;
  }

  static Price parse(String body, LocalDate day) throws IOException {
    var root = JSON.readTree(body);
    if (root == null) throw new IOException("Empty REC response");
    String err =
        root.path("OpenAPI_ServiceResponse").path("cmmMsgHeader").path("returnReasonCode").asText();
    if (!err.isEmpty()) return error(err);
    var response = root.has("response") ? root.get("response") : root;
    String code = response.path("header").path("resultCode").asText();
    if (!code.matches("0+")) return error(code);
    var data = response.path("body");
    int count = data.path("totalCount").asInt(-1);
    var items = data.path("items");
    if (items.has("item")) items = items.get("item");
    if (count == 0
        && (items.isMissingNode()
            || items.isNull()
            || (items.isArray() && items.isEmpty())
            || items.isTextual() && items.asText().isBlank())) return null;
    if (count != 1 || items.isArray() && items.size() != 1)
      throw new IOException("Unexpected REC daily result count");
    var row = items.isArray() ? items.get(0) : items;
    if (!BASIC.format(day).equals(row.path("bzDd").asText().replace("-", "")))
      throw new IOException("REC trading date mismatch");
    long land = volume(row, "landTrdRecValue");
    long jeju = volume(row, "jejuTrdRecValue");
    long total = Math.addExact(land, jeju);
    if (row.hasNonNull("totRecValue") && total != volume(row, "totRecValue"))
      throw new IllegalArgumentException("REC volume mismatch");
    if (total == 0) return new Price(null, 0);
    BigDecimal sum = cost(row, "landAvgPrc", land).add(cost(row, "jejuAvgPrc", jeju));
    return new Price(sum.divide(BigDecimal.valueOf(total), 9, RoundingMode.HALF_UP), total);
  }

  private static Price error(String code) throws IOException {
    return switch (code) {
      case "03", "3" -> null;
      case "20", "30", "31", "32", "33" -> throw new KeyRejected();
      default -> throw new IOException("REC provider error");
    };
  }

  private static long volume(JsonNode row, String name) {
    return number(row, name).longValueExact();
  }

  private static BigDecimal cost(JsonNode row, String name, long volume) {
    return volume == 0 ? BigDecimal.ZERO : number(row, name).multiply(BigDecimal.valueOf(volume));
  }

  private static BigDecimal number(JsonNode row, String field) {
    String raw = row.path(field).asText("").strip();
    if (!raw.matches("(?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\\.[0-9]+)?"))
      throw new IllegalArgumentException("Invalid REC field: " + field);
    return new BigDecimal(raw.replace(",", ""));
  }
}

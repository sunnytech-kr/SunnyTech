package com.sunnytech.batch;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class KoenSolarClient {
  private static final String ENDPOINT = "https://apis.data.go.kr/B551893/solar-power-by-hour/list";
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  private final ObjectMapper json =
      new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

  List<BigDecimal> read(String key, LocalDate date, String plant, String unit, BigDecimal toKwh)
      throws IOException, InterruptedException {
    String day = date.format(DateTimeFormatter.BASIC_ISO_DATE);
    List<BigDecimal> match = null;
    for (int page = 1; ; page++) {
      if (page > 1000) throw new IOException("KOEN page limit exceeded");
      Thread.sleep(250);
      URI uri =
          URI.create(
              ENDPOINT
                  + "?startD="
                  + day
                  + "&endD="
                  + day
                  + "&page="
                  + page
                  + "&size=100&serviceKey="
                  + URLEncoder.encode(key, StandardCharsets.UTF_8));
      var request =
          HttpRequest.newBuilder(uri)
              .timeout(Duration.ofSeconds(30))
              .header("Accept", "application/json")
              .GET()
              .build();
      HttpResponse<String> response;
      try {
        response = http.send(request, HttpResponse.BodyHandlers.ofString());
      } catch (IOException e) {
        throw new IOException("남동발전 API에 연결할 수 없습니다.");
      }
      if (response.statusCode() != 200) throw new IOException("남동발전 HTTP " + response.statusCode());
      JsonNode root = json.readTree(response.body());
      if (root == null) throw new IOException("빈 API 응답");
      // KOEN spells the envelope "reponse" in its live JSON.
      JsonNode envelope = root.has("reponse") ? root.get("reponse") : root;
      if (root.has("response")) envelope = root.get("response");
      String code = envelope.path("header").path("resultCode").asText();
      if (!code.matches("0+|200")) throw new IOException("남동발전 API 오류: " + code);
      JsonNode body = envelope.path("body");
      if (!body.path("content").isArray() || !body.path("last").isBoolean())
        throw new IOException("예상과 다른 API 응답 구조");
      for (JsonNode row : body.path("content")) {
        if (!plant.equals(row.path("ippt").asText())
            || !unit.equals(row.path("hogi").asText())
            || !day.equals(row.path("dgenYmd").asText().replace("-", ""))) continue;
        if (match != null || "D".equals(row.path("eaidml").asText()))
          throw new IOException("중복 또는 삭제된 발전실적");
        match = hourly(row, toKwh);
      }
      if (body.path("last").booleanValue()) break;
      if (page >= body.path("totalPages").asInt(0) || body.path("content").isEmpty())
        throw new IOException("페이지 정보 불일치");
    }
    if (match == null) throw new IOException("요청한 발전소·호기·날짜의 실적이 없습니다.");
    return match;
  }

  static List<BigDecimal> hourly(JsonNode row, BigDecimal toKwh) throws IOException {
    List<BigDecimal> values = new ArrayList<>(24);
    for (int hour = 1; hour <= 24; hour++) {
      String field = String.format(Locale.ROOT, "qhorGen%02d", hour);
      JsonNode value = row.get(field);
      if (value == null) throw new IOException("누락된 열: " + field);
      if (value.isNull()) {
        values.add(null);
        continue;
      }
      if (!value.isNumber() || value.decimalValue().signum() < 0)
        throw new IOException("유효하지 않은 발전량: " + field);
      values.add(value.decimalValue().multiply(toKwh));
    }
    return values;
  }
}

package com.sunnytech.api.forecast;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunnytech.api.analysis.service.RiskService;
import com.sunnytech.api.forecast.repository.ForecastHistoryMapper.Total;
import com.sunnytech.api.forecast.service.ForecastService;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.env.StandardEnvironment;

@EnabledIfEnvironmentVariable(named = "TEST_LOCAL_AI", matches = "true")
class AiConnectionTest {
  @Test
  void springAndFastApiAgreeOnForecastRiskAndSearch() {
    var client = new AiClient(new StandardEnvironment(), new ObjectMapper());
    var start = YearMonth.of(2026, 12);
    var time = OffsetDateTime.parse("2026-12-01T09:00:00+09:00");
    var history =
        IntStream.rangeClosed(1, 12)
            .mapToObj(
                i -> {
                  var m = start.minusMonths(13 - i);
                  var hours = m.lengthOfMonth() * 24L;
                  return new Total(
                      m.getYear(),
                      m.getMonthValue(),
                      hours,
                      hours,
                      BigDecimal.valueOf(1000),
                      BigDecimal.valueOf(120000),
                      BigDecimal.valueOf(700000),
                      BigDecimal.TEN,
                      m.lengthOfMonth(),
                      null,
                      0);
                })
            .toList();
    var service = new ForecastService((id, end, cutoff) -> history, client);
    var forecast = service.forecast(1, time, start, 13);
    assertThat(forecast.months()).hasSize(13);
    assertThat(forecast.months().get(12).generationKwh()).isEqualByComparingTo("1000");
    assertThat(new RiskService(service, client).risk(1, time, BigDecimal.ONE, 0)).isEqualTo("LOW");
    assertThat(
            client
                .post(
                    "/internal/v1/search-conditions", Map.of("query", "전남 지역에서 예상 배당률 8% 이상인 발전소"))
                .at("/conditions/region")
                .asText())
        .isEqualTo("JEONNAM");
  }
}

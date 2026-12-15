package com.sunnytech.api.analysis.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.sunnytech.api.forecast.AiClient;
import com.sunnytech.api.forecast.service.ForecastService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class RiskService {
  private final ForecastService forecasts;
  private final AiClient ai;

  public RiskService(ForecastService forecasts, AiClient ai) {
    this.forecasts = forecasts;
    this.ai = ai;
  }

  record Assessment(String level, String json) {}

  public String risk(long plantId, OffsetDateTime asOf, BigDecimal weight, long monthlyCost) {
    var result = assess(plantId, asOf, weight, monthlyCost);
    return result == null ? null : result.level();
  }

  Assessment assess(long plantId, OffsetDateTime asOf, BigDecimal weight, long monthlyCost) {
    try {
      var history = forecasts.history(plantId, asOf);
      if (history.size() < 12) return null;
      var months =
          history.stream()
              .map(
                  m -> {
                    var price = m.smpPrice().add(m.recPrice().movePointLeft(3).multiply(weight));
                    var income =
                        m.generationKwh()
                            .multiply(price)
                            .subtract(BigDecimal.valueOf(monthlyCost))
                            .max(BigDecimal.ZERO);
                    return Map.of(
                        "month",
                        m.month().toString(),
                        "generationKwh",
                        m.generationKwh(),
                        "smpPriceKrwPerKwh",
                        m.smpPrice(),
                        "recPriceKrwPerRec",
                        m.recPrice(),
                        "distributableIncomeKrw",
                        income.setScale(0, RoundingMode.HALF_UP));
                  })
              .toList();
      var response =
          ai.post(
              "/internal/v1/risk-analysis",
              Map.of("plantId", plantId, "asOf", asOf.toString(), "monthlyHistory", months));
      if (response == null) return null;
      var level = response.path("riskLevel").asText();
      if (!matches(response, plantId)
          || !Set.of("LOW", "MEDIUM", "HIGH").contains(level)
          || !response.path("riskScore").isNumber()
          || !(response.path("riskScore").asDouble() >= 0
              && response.path("riskScore").asDouble() <= 100)) return null;
      return new Assessment(level, response.toString());
    } catch (IllegalStateException | IllegalArgumentException ex) {
      return null;
    }
  }

  private boolean matches(JsonNode response, long id) {
    var plant = response.path("plantId");
    return plant.isIntegralNumber() && plant.canConvertToLong() && plant.longValue() == id;
  }
}

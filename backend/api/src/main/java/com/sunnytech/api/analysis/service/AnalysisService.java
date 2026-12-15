package com.sunnytech.api.analysis.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunnytech.api.analysis.dto.AnalysisResponse;
import com.sunnytech.api.analysis.repository.AnalysisMapper;
import com.sunnytech.api.analysis.repository.AnalysisMapper.Row;
import com.sunnytech.api.forecast.AiClient;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.global.time.KoreanTime;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class AnalysisService {
  private static final BigDecimal ZERO = BigDecimal.ZERO;
  private static final Pattern NUMBER = Pattern.compile("[-+]?\\d+(?:\\.\\d+)?");
  private final AnalysisMapper mapper;
  private final RiskService risks;
  private final AiClient ai;
  private final ObjectMapper json;

  AnalysisService(AnalysisMapper mapper, RiskService risks, AiClient ai, ObjectMapper json) {
    this.mapper = mapper;
    this.risks = risks;
    this.ai = ai;
    this.json = json;
  }

  public AnalysisResponse analyze(long id, long horizon, long units) {
    if (!Set.of(1L, 3L, 6L, 12L).contains(horizon))
      throw new BusinessException(ErrorCode.INVALID_HORIZON);
    if (units <= 0) throw new BusinessException(ErrorCode.INVALID_QUANTITY);
    var rows = mapper.latest(id);
    if (rows.isEmpty()) throw new BusinessException(ErrorCode.PLANT_NOT_FOUND);
    Row first = rows.get(0);
    if (rows.size() != 12
        || first.weight() == null
        || first.cost() == null
        || first.issued() == null
        || first.price() == null
        || first.value() == null
        || first.discount() == null
        || first.startMonth() == null
        || first.dataAsOf() == null
        || first.asOf() == null
        || first.model() == null) throw unavailable();
    for (int i = 0; i < 12; i++) {
      Row month = rows.get(i);
      if (!first.startMonth().plusMonths(i).equals(month.month())
          || month.generation().signum() < 0
          || month.rec().signum() < 0) throw unavailable();
    }
    OffsetDateTime asOf = KoreanTime.fromUtc(first.asOf());
    var period = estimate(rows.subList(0, (int) horizon), BigDecimal.valueOf(units));
    var annual = estimate(rows, BigDecimal.ONE);
    var perUnit = first.annualDividend() != null ? first.annualDividend() : annual.dividend();
    var annualRate = perUnit.movePointRight(2).divide(first.price(), 8, RoundingMode.HALF_UP);
    var unitValue = first.value().divide(first.issued(), 0, RoundingMode.DOWN);
    var assumptions =
        Map.<String, Object>of(
            "discountRatePct",
            first.discount(),
            "recWeight",
            first.weight(),
            "generationModel",
            "PREVIOUS_YEAR_SAME_MONTH",
            "marketPriceModel",
            "RECENT_COMPLETED_MONTHS");
    var warnings = warnings(first.warnings());
    warnings.add("모든 예측 월에 요청한 수량을 계속 보유한다고 가정하며, 미래 수익은 확정값이 아닙니다.");
    String risk = risk(first, asOf);
    if (risk == null) warnings.add("위험도 분석 결과가 없습니다.");
    var input =
        Map.ofEntries(
            Map.entry("plantId", id),
            Map.entry("asOf", asOf.toString()),
            Map.entry("dataAsOf", first.dataAsOf().toString()),
            Map.entry("currentUnitPriceKrw", first.price()),
            Map.entry("estimatedUnitValueKrw", unitValue),
            Map.entry("estimatedAnnualDividendPerUnitKrw", perUnit),
            Map.entry("expectedAnnualDividendYieldPct", annualRate),
            Map.entry("forecastAnnualGenerationKwh", annual.generation()),
            Map.entry("estimatedAnnualRevenueKrw", annual.smp().add(annual.rec())),
            Map.entry("annualOperatingCostKrw", annual.cost()),
            Map.entry("estimatedAnnualDistributableIncomeKrw", annual.net()),
            Map.entry("assumptions", assumptions));
    var summary = explain(id, input, annualRate);
    return new AnalysisResponse(
        id,
        asOf,
        first.dataAsOf(),
        (int) horizon,
        units,
        period.generation(),
        period.smp(),
        period.rec(),
        period.cost(),
        period.net(),
        period.dividend(),
        unitValue,
        annualRate,
        risk,
        first.model(),
        "FORECAST",
        summary == null ? "FALLBACK" : "COMPLETED",
        assumptions,
        summary == null
            ? "저장된 예측과 현재 기준가격으로 계산한 연간 모의 배당률은 "
                + annualRate.stripTrailingZeros().toPlainString()
                + "%입니다."
            : summary,
        warnings);
  }

  private BusinessException unavailable() {
    return new BusinessException(ErrorCode.FORECAST_UNAVAILABLE);
  }

  private List<String> warnings(String raw) {
    var result = new ArrayList<String>();
    if (raw == null) return result;
    try {
      var list = json.readTree(raw);
      // Some JDBC drivers return a JSON string containing the serialized array.
      if (list.isTextual()) list = json.readTree(list.textValue());
      if (!list.isArray()) throw unavailable();
      for (var item : list) if (item.isTextual()) result.add(item.textValue());
      return result;
    } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
      throw unavailable();
    }
  }

  private record Estimate(
      BigDecimal generation,
      BigDecimal smp,
      BigDecimal rec,
      BigDecimal cost,
      BigDecimal net,
      BigDecimal dividend) {}

  private Estimate estimate(List<Row> rows, BigDecimal units) {
    var generation = ZERO;
    var smp = ZERO;
    var rec = ZERO;
    var cost = ZERO;
    var net = ZERO;
    var dividend = ZERO;
    for (Row row : rows) {
      var power = row.generation().multiply(row.smp());
      var certificates =
          row.generation().movePointLeft(3).multiply(row.weight()).multiply(row.rec());
      var distributable = power.add(certificates).subtract(row.cost()).max(ZERO);
      generation = generation.add(row.generation());
      smp = smp.add(power);
      rec = rec.add(certificates);
      cost = cost.add(row.cost());
      net = net.add(distributable);
      // Round each month's account share only after multiplying by the entire requested position.
      dividend =
          dividend.add(distributable.multiply(units).divide(row.issued(), 0, RoundingMode.DOWN));
    }
    return new Estimate(
        generation,
        smp.setScale(0, RoundingMode.HALF_UP),
        rec.setScale(0, RoundingMode.HALF_UP),
        cost,
        net.setScale(0, RoundingMode.HALF_UP),
        dividend);
  }

  private String risk(Row first, OffsetDateTime asOf) {
    if (first.risk() != null) return first.risk();
    var result = risks.assess(first.plantId(), asOf, first.weight(), first.cost().longValueExact());
    if (result == null) return null;
    mapper.cacheRisk(first.valuationId(), result.level(), result.json());
    return result.level();
  }

  private boolean matches(JsonNode response, long id) {
    var plant = response.path("plantId");
    return plant.isIntegralNumber() && plant.canConvertToLong() && plant.longValue() == id;
  }

  private String explain(long id, Object input, BigDecimal rate) {
    try {
      var response = ai.post("/internal/v1/plant-analysis", input);
      if (response == null || !response.path("summary").isTextual()) return null;
      String summary = response.path("summary").textValue();
      if (!matches(response, id)
          || !"COMPLETED".equals(response.path("status").asText())
          || summary.isBlank()
          || summary.length() > 500) return null;
      var numbers = NUMBER.matcher(summary);
      while (numbers.find()) {
        if (!summary.startsWith("%", numbers.end())
            || new BigDecimal(numbers.group()).compareTo(rate) != 0) return null;
      }
      return summary;
    } catch (IllegalStateException | IllegalArgumentException ex) {
      return null;
    }
  }
}

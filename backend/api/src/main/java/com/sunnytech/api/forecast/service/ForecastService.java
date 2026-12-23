package com.sunnytech.api.forecast.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.sunnytech.api.forecast.AiClient;
import com.sunnytech.api.forecast.repository.ForecastHistoryMapper;
import com.sunnytech.api.global.time.KoreanTime;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class ForecastService {
  private final ForecastHistoryMapper mapper;
  private final AiClient client;

  public ForecastService(ForecastHistoryMapper mapper, AiClient client) {
    this.mapper = mapper;
    this.client = client;
  }

  public record Result(
      LocalDate dataAsOf, String modelVersion, List<Month> months, List<String> warnings) {}

  public record Month(
      YearMonth month, BigDecimal generationKwh, BigDecimal smpPrice, BigDecimal recPrice) {}

  private record Generation(String month, BigDecimal generationKwh, String dataStatus) {}

  private record Market(
      String month,
      BigDecimal smpPriceKrwPerKwh,
      BigDecimal recPriceKrwPerRec,
      BigDecimal generationKwh,
      BigDecimal tradeVolume,
      String dataStatus) {}

  private record History(List<Generation> generation, List<Market> market) {}

  public List<Month> history(long plantId, OffsetDateTime asOf) {
    return inputs(plantId, koreanTime(asOf)).market().stream()
        .map(
            m ->
                new Month(
                    YearMonth.parse(m.month()),
                    m.generationKwh(),
                    m.smpPriceKrwPerKwh(),
                    m.recPriceKrwPerRec()))
        .toList();
  }

  public Result forecast(long plantId, OffsetDateTime asOf, YearMonth start, int horizon) {
    OffsetDateTime cutoff = koreanTime(asOf);
    if (plantId <= 0 || horizon < 1 || horizon > 13 || start.isBefore(YearMonth.from(cutoff)))
      throw new IllegalArgumentException("Invalid forecast interval");
    History history = inputs(plantId, cutoff);
    if (history.market().isEmpty()) throw new IllegalArgumentException("Missing market history");
    var request =
        Map.of(
            "plantId",
            plantId,
            "asOf",
            cutoff.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            "forecastStartMonth",
            start.toString(),
            "horizonMonths",
            horizon,
            "generationHistory",
            history.generation(),
            "marketHistory",
            history.market());
    JsonNode response = client.post("/internal/v1/forecasts", request);
    String lastMonth = history.market().get(history.market().size() - 1).month();
    return validate(
        response, plantId, cutoff, start, horizon, YearMonth.parse(lastMonth).atEndOfMonth());
  }

  private static OffsetDateTime koreanTime(OffsetDateTime time) {
    return time.atZoneSameInstant(KoreanTime.ZONE)
        .toOffsetDateTime()
        .truncatedTo(ChronoUnit.MICROS);
  }

  // KPX market rules 11.1.6. Only closures on Tuesdays and Thursdays affect coverage.
  private static final Set<LocalDate> REC_CLOSURES =
      Set.of(
          LocalDate.of(2024, 6, 6),
          LocalDate.of(2024, 8, 15),
          LocalDate.of(2024, 9, 17),
          LocalDate.of(2024, 10, 1),
          LocalDate.of(2024, 10, 3),
          LocalDate.of(2025, 1, 28),
          LocalDate.of(2025, 1, 30),
          LocalDate.of(2025, 5, 1),
          LocalDate.of(2025, 5, 6),
          LocalDate.of(2025, 6, 3),
          LocalDate.of(2025, 10, 7),
          LocalDate.of(2025, 10, 9),
          LocalDate.of(2025, 12, 25),
          LocalDate.of(2026, 1, 1),
          LocalDate.of(2026, 2, 17),
          LocalDate.of(2026, 5, 5),
          LocalDate.of(2026, 9, 24));

  private static boolean hasRecCoverage(YearMonth month, ForecastHistoryMapper.Total total) {
    if (total.recDays() == month.lengthOfMonth()) return true;
    if (total.recDates() == null) return false;
    var observed = new HashSet<Integer>();
    for (String day : total.recDates().split(",")) observed.add(Integer.parseInt(day));
    for (int day = 1; day <= month.lengthOfMonth(); day++) {
      LocalDate date = month.atDay(day);
      DayOfWeek weekday = date.getDayOfWeek();
      if (weekday != DayOfWeek.TUESDAY && weekday != DayOfWeek.THURSDAY) continue;
      if (!observed.remove(day) && !REC_CLOSURES.contains(date)) return false;
    }
    return observed.isEmpty();
  }

  private History inputs(long plantId, OffsetDateTime cutoff) {
    var end = YearMonth.from(cutoff).atDay(1).atStartOfDay();
    var generation = new ArrayList<Generation>();
    var market = new ArrayList<Market>();
    for (var total : mapper.totals(plantId, end, cutoff.toLocalDateTime())) {
      var month = YearMonth.of(total.year(), total.month());
      if (total.hours() != month.lengthOfMonth() * 24L) continue;
      // Retain measured zero generation, but do not derive an SMP price with zero weight.
      generation.add(new Generation(month.toString(), total.kwh(), "COMPLETE"));
      if (total.pricedHours() != total.hours()
          || total.kwh().signum() == 0
          || !hasRecCoverage(month, total)
          || total.invalidDays() != 0
          || total.volume() == null
          || total.volume().signum() <= 0) continue;
      market.add(
          new Market(
              month.toString(),
              total.smpRevenue().divide(total.kwh(), 9, RoundingMode.HALF_UP),
              total.turnover().divide(total.volume(), 9, RoundingMode.HALF_UP),
              total.kwh(),
              total.volume(),
              "COMPLETE"));
    }
    return new History(generation, market);
  }

  public static String generationModel(String version) {
    return switch (version) {
      case "seasonal-mean-v1" -> "HISTORICAL_SAME_MONTH_MEAN";
      case "seasonal-baseline-v1" -> "PREVIOUS_YEAR_SAME_MONTH";
      default -> throw new IllegalStateException("Unknown forecast model");
    };
  }

  static Result validate(
      JsonNode response,
      long plantId,
      OffsetDateTime cutoff,
      YearMonth start,
      int horizon,
      LocalDate dataAsOf) {
    require(response != null && response.isObject());
    JsonNode id = response.path("plantId");
    require(id.isIntegralNumber() && id.canConvertToLong() && id.longValue() == plantId);
    try {
      require(OffsetDateTime.parse(response.path("asOf").asText()).isEqual(cutoff));
    } catch (DateTimeParseException ex) {
      throw new IllegalStateException("Invalid forecast time", ex);
    }
    String model = response.path("modelVersion").asText();
    String generation = generationModel(model);
    require(generation.equals(response.path("assumptions").path("generationModel").asText()));
    JsonNode rows = response.path("forecastMonths");
    require(rows.isArray() && rows.size() == horizon);
    var months = new ArrayList<Month>();
    for (JsonNode row : rows) {
      YearMonth expected = start.plusMonths(months.size());
      require(expected.toString().equals(row.path("month").asText()));
      months.add(
          new Month(
              expected,
              number(row, "estimatedGenerationKwh", false),
              number(row, "estimatedSmpPriceKrwPerKwh", true),
              number(row, "estimatedRecPriceKrwPerRec", false)));
    }
    JsonNode messages = response.path("warnings");
    require(messages.isArray());
    var warnings = new ArrayList<String>();
    for (JsonNode message : messages) {
      require(message.isTextual());
      warnings.add(message.textValue());
    }
    return new Result(dataAsOf, model, List.copyOf(months), List.copyOf(warnings));
  }

  private static BigDecimal number(JsonNode row, String name, boolean signed) {
    JsonNode node = row.path(name);
    require(node.isNumber() && Double.isFinite(node.doubleValue()));
    BigDecimal value = node.decimalValue().setScale(9, RoundingMode.HALF_UP);
    require(value.precision() <= 24 && (signed || node.decimalValue().signum() >= 0));
    return value;
  }

  private static void require(boolean valid) {
    if (!valid) throw new IllegalStateException("Invalid forecast response");
  }
}

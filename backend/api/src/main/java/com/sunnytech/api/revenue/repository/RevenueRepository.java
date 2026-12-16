package com.sunnytech.api.revenue.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public class RevenueRepository {
  private final RevenueMapper mapper;

  RevenueRepository(RevenueMapper mapper) {
    this.mapper = mapper;
  }

  public record Plant(String region, BigDecimal weight, BigDecimal cost, LocalDateTime issued) {}

  public record Energy(long hours, long pricedHours, BigDecimal kwh, BigDecimal smp) {}

  public record Rec(BigDecimal turnover, BigDecimal volume, int invalidDays) {}

  public Optional<Plant> findPlant(long plantId) {
    return mapper.findPlant(plantId);
  }

  public Map<YearMonth, Energy> monthlyEnergy(
      long plantId,
      String region,
      LocalDateTime start,
      LocalDateTime end,
      LocalDateTime issueMonthStart,
      LocalDateTime eligibleFrom) {
    var result = new HashMap<YearMonth, Energy>();
    for (var row :
        mapper.monthlyEnergy(plantId, region, start, end, issueMonthStart, eligibleFrom)) {
      result.put(
          YearMonth.of(row.year(), row.month()),
          new Energy(row.hours(), row.pricedHours(), row.kwh(), row.smp()));
    }
    return result;
  }

  public Map<YearMonth, Rec> monthlyRec(String region, LocalDateTime start, LocalDateTime end) {
    var result = new HashMap<YearMonth, Rec>();
    for (var row : mapper.monthlyRec(region, start.toLocalDate(), end.toLocalDate())) {
      result.put(
          YearMonth.of(row.year(), row.month()),
          new Rec(row.turnover(), row.volume(), row.invalidDays()));
    }
    return result;
  }
}

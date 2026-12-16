package com.sunnytech.api.generation;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

public enum GenerationGranularity {
  TOTAL,
  HOURLY,
  DAILY,
  MONTHLY;

  public LocalDate maxEndDate(LocalDate from) {
    return switch (this) {
      case HOURLY -> from.plusDays(31);
      case DAILY -> from.plusYears(1);
      case MONTHLY, TOTAL -> from.plusYears(5);
    };
  }

  public LocalDateTime next(LocalDateTime start) {
    return switch (this) {
      case HOURLY -> start.plusHours(1);
      case DAILY -> start.plusDays(1);
      case MONTHLY -> start.withDayOfMonth(1).plusMonths(1);
      case TOTAL -> throw new IllegalStateException("TOTAL has no series");
    };
  }

  public String period(LocalDateTime start) {
    return switch (this) {
      case TOTAL -> "";
      case MONTHLY -> YearMonth.from(start).toString();
      case DAILY -> start.toLocalDate().toString();
      case HOURLY ->
          start.atZone(ZoneId.of("Asia/Seoul")).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    };
  }
}

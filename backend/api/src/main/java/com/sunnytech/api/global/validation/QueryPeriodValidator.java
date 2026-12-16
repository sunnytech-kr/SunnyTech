package com.sunnytech.api.global.validation;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;

public final class QueryPeriodValidator {
  private QueryPeriodValidator() {}

  public static void validateMonths(YearMonth from, YearMonth to, int maximumMonths) {
    validateDates(from.atDay(1), to.atDay(1));
    if (ChronoUnit.MONTHS.between(from, to) > maximumMonths) {
      throw new BusinessException(ErrorCode.INVALID_PERIOD);
    }
  }

  public static void validateDates(LocalDate from, LocalDate to) {
    if (from.getYear() < 1000
        || from.getYear() > 9999
        || to.getYear() < 1000
        || to.getYear() > 9999
        || !from.isBefore(to)) {
      throw new BusinessException(ErrorCode.INVALID_PERIOD);
    }
  }
}

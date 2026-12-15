package com.sunnytech.api.global.history;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;

public record HistoryQuery(LocalDateTime fromUtc, LocalDateTime toUtc, int page, int size) {
  private static final ZoneOffset KST = ZoneOffset.ofHours(9);

  public static HistoryQuery parse(String from, String to, String page, String size) {
    var start = midnightUtc(from);
    var end = midnightUtc(to);
    if (start != null && end != null && !start.isBefore(end)) {
      throw new BusinessException(ErrorCode.INVALID_PERIOD);
    }
    int pageNumber = parseNumber(page, 0);
    int pageSize = parseNumber(size, 20);
    if (pageSize < 1 || pageSize > 100) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    return new HistoryQuery(start, end, pageNumber, pageSize);
  }

  private static LocalDateTime midnightUtc(String value) {
    if (value == null) {
      return null;
    }
    if (value.length() != 10 || value.startsWith("0000")) {
      throw new BusinessException(ErrorCode.INVALID_PERIOD);
    }
    try {
      return LocalDate.parse(value)
          .atStartOfDay()
          .atOffset(KST)
          .withOffsetSameInstant(ZoneOffset.UTC)
          .toLocalDateTime();
    } catch (DateTimeParseException e) {
      throw new BusinessException(ErrorCode.INVALID_PERIOD);
    }
  }

  private static int parseNumber(String value, int defaultValue) {
    if (value == null) {
      return defaultValue;
    }
    if (!value.matches("[0-9]+")) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    try {
      return Integer.parseInt(value);
    } catch (NumberFormatException e) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
  }

  public long offset() {
    return (long) page * size;
  }

  public static OffsetDateTime inKst(LocalDateTime utc) {
    return utc.atOffset(ZoneOffset.UTC).withOffsetSameInstant(KST);
  }

  public <T> PageResponse<T> result(List<T> items, long totalElements) {
    long totalPages = totalElements == 0 ? 0 : 1 + (totalElements - 1) / size;
    return new PageResponse<>(items, page, size, totalElements, totalPages, page + 1L < totalPages);
  }
}

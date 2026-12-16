package com.sunnytech.api.dividend.dto;

import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;

public record DividendListResponse(
    List<Item> items, int page, int size, long totalElements, long totalPages, boolean hasNext) {
  public record Item(
      long dividendId,
      long plantId,
      String plantName,
      YearMonth settlementMonth,
      long scheduledAmountKrw,
      Long paidAmountKrw,
      String status,
      OffsetDateTime paidAt,
      long holdingUnitSeconds,
      OffsetDateTime periodStartAt,
      OffsetDateTime periodEndAt) {}
}

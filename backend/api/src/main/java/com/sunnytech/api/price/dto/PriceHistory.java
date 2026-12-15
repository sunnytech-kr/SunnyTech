package com.sunnytech.api.price.dto;

import java.time.OffsetDateTime;
import java.util.List;

public record PriceHistory(long plantId, String priceType, List<Item> items) {
  public record Item(
      OffsetDateTime valuedAt,
      long unitPriceKrw,
      String priceVersion,
      OffsetDateTime effectiveAt,
      OffsetDateTime validUntilAt,
      String tradingStatus) {}
}

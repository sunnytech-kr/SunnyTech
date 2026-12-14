package com.sunnytech.api.portfolio.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

public record HoldingsResponse(List<Item> items) {
  public record Item(
      long plantId,
      String plantName,
      long quantity,
      BigDecimal averagePurchasePriceKrw,
      long acquisitionCostKrw,
      Long currentUnitPriceKrw,
      BigDecimal marketValueKrw,
      BigDecimal unrealizedPnlKrw,
      BigDecimal returnPct,
      BigDecimal allocationPct,
      String priceVersion,
      boolean priceExpired,
      OffsetDateTime priceValidUntilAt) {}
}

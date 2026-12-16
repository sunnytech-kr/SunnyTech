package com.sunnytech.api.revenue.dto;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;

public record RevenueResponse(long plantId, String dataType, List<Item> items) {
  public record Item(
      YearMonth month,
      BigDecimal generationKwh,
      BigDecimal smpWeightedAverageKrwPerKwh,
      BigDecimal smpRevenueKrw,
      BigDecimal recQuantity,
      BigDecimal recPriceKrwPerRec,
      BigDecimal recRevenueKrw,
      BigDecimal totalRevenueKrw,
      BigDecimal operatingCostKrw,
      BigDecimal operatingPnlKrw,
      BigDecimal distributableIncomeKrw,
      String dataStatus,
      boolean settlementEligible) {}
}

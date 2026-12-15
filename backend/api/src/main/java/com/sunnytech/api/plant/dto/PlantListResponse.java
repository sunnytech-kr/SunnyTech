package com.sunnytech.api.plant.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record PlantListResponse(
    List<Item> items, int page, int size, long totalElements, long totalPages, boolean hasNext) {
  public record Item(
      long plantId,
      String name,
      String region,
      BigDecimal capacityKw,
      long unitPriceKrw,
      Long totalUnits,
      Long availableUnits,
      BigDecimal expectedAnnualDividendYieldPct,
      String riskLevel,
      String status,
      LocalDate dataAsOf) {}
}

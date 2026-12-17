package com.sunnytech.api.plantadmin.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record PlantAdminListResponse(
    List<Item> items,
    int page,
    int size,
    long totalElements,
    long totalPages,
    boolean hasNext,
    long issuedCount,
    long draftCount) {
  public record Item(
      long plantId,
      String name,
      boolean issued,
      Long totalUnits,
      Long availableUnits,
      Long unitPriceKrw,
      String status,
      BigDecimal capacityKw,
      BigDecimal recWeight,
      Long monthlyOperatingCostKrw,
      BigDecimal discountRatePct,
      LocalDate operationStartDate,
      LocalDate operationEndDate,
      Long targetInitialPriceKrw) {}
}

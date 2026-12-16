package com.sunnytech.api.plant.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

public record PlantDetailResponse(
    long plantId,
    String name,
    String description,
    String region,
    String marketRegion,
    BigDecimal capacityKw,
    LocalDate operationStartDate,
    LocalDate operationEndDate,
    BigDecimal recWeight,
    Long monthlyOperatingCostKrw,
    Long unitPriceKrw,
    String priceVersion,
    Long totalUnits,
    Long availableUnits,
    BigDecimal expectedAnnualDividendYieldPct,
    String status,
    boolean buyable,
    boolean redeemable,
    OffsetDateTime priceUpdatedAt,
    OffsetDateTime validUntilAt,
    String operationStatus,
    LocalDate dataAsOf,
    String dataType) {}

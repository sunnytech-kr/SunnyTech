package com.sunnytech.api.plantadmin.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record PlantRegistration(
    String name,
    String description,
    String region,
    BigDecimal capacityKw,
    String sourceCode,
    String externalId,
    String marketRegion,
    LocalDate operationStartDate,
    LocalDate operationEndDate,
    long targetInitialPriceKrw,
    BigDecimal discountRatePct,
    BigDecimal recWeight,
    long monthlyOperatingCostKrw) {}

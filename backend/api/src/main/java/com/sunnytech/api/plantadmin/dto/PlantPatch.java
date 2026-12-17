package com.sunnytech.api.plantadmin.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record PlantPatch(
    String name,
    boolean hasDescription,
    String description,
    String region,
    BigDecimal capacityKw,
    BigDecimal recWeight,
    Long monthlyOperatingCostKrw,
    BigDecimal discountRatePct,
    LocalDate operationStartDate,
    LocalDate operationEndDate,
    Long targetInitialPriceKrw) {}

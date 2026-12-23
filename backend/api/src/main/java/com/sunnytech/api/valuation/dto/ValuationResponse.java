package com.sunnytech.api.valuation.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

public record ValuationResponse(
    long valuationId,
    long plantId,
    String valuationStatus,
    String analysisStatus,
    boolean issued,
    boolean priceChanged,
    Long previousUnitPriceKrw,
    Long newUnitPriceKrw,
    String priceVersion,
    long estimatedPlantValueKrw,
    BigDecimal discountRatePct,
    BigDecimal remainingOperationYears,
    LocalDate dataAsOf,
    OffsetDateTime valuedAt) {}

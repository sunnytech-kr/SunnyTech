package com.sunnytech.api.analysis.dto;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public record AnalysisResponse(
    long plantId,
    OffsetDateTime asOf,
    LocalDate dataAsOf,
    int horizonMonths,
    long units,
    BigDecimal forecastGenerationKwh,
    BigDecimal estimatedSmpRevenueKrw,
    BigDecimal estimatedRecRevenueKrw,
    BigDecimal estimatedOperatingCostKrw,
    BigDecimal estimatedDistributableIncomeKrw,
    BigDecimal estimatedDividendKrw,
    BigDecimal estimatedUnitValueKrw,
    BigDecimal expectedAnnualDividendYieldPct,
    String riskLevel,
    String modelVersion,
    String dataType,
    String analysisStatus,
    Map<String, Object> assumptions,
    String explanation,
    List<String> warnings) {}

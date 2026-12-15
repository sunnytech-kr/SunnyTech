package com.sunnytech.api.dividend.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;

public record DividendDetailResponse(
    long dividendId,
    long settlementId,
    long plantId,
    YearMonth settlementMonth,
    BigDecimal generationKwh,
    Long smpRevenueKrw,
    Long recRevenueKrw,
    Long operatingCostKrw,
    Long distributableIncomeKrw,
    Long totalIssuedUnits,
    long scheduledAmountKrw,
    Long paidAmountKrw,
    String status,
    OffsetDateTime paidAt,
    long holdingUnitSeconds,
    OffsetDateTime periodStartAt,
    OffsetDateTime periodEndAt,
    long settlementDurationSeconds,
    BigDecimal allocatedSmpRevenueKrw,
    BigDecimal allocatedRecRevenueKrw,
    BigDecimal allocatedOperatingCostKrw,
    BigDecimal allocatedPnlKrw,
    BigDecimal allocationFactor,
    String rawPnlNumerator,
    String rawPnlDenominator,
    String payoutNumerator,
    String payoutDenominator,
    BigDecimal accountingAdjustmentKrw) {}

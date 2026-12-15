package com.sunnytech.api.settlementstatus.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;

public record SettlementRunStatusResponse(
    long settlementId,
    long runId,
    long plantId,
    YearMonth settlementMonth,
    Long totalRecipients,
    Long paidRecipients,
    Long failedRecipients,
    Long pendingRecipients,
    BigDecimal totalScheduledAmountKrw,
    BigDecimal totalPaidAmountKrw,
    Long distributableIncomeKrw,
    BigDecimal remainingBusinessAmountKrw,
    OffsetDateTime startedAt,
    OffsetDateTime completedAt,
    String failureCode,
    String runStatus,
    String settlementStatus,
    Long settlementDurationSeconds,
    Long totalIssuedUnits,
    Long platformUnitSeconds,
    BigDecimal userUnitSeconds,
    BigDecimal platformAllocatedPnlKrw,
    BigDecimal allocationFactor,
    Long platformAmountKrw,
    Long roundingRemainderKrw,
    Long skippedRecipients,
    String reconciliationResult) {}

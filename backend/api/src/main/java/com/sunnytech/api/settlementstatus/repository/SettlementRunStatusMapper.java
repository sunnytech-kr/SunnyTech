package com.sunnytech.api.settlementstatus.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SettlementRunStatusMapper {
  Snapshot findRun(@Param("runId") long runId);

  record Snapshot(
      long settlementId,
      long runId,
      long plantId,
      LocalDate settlementMonth,
      LocalDateTime startedAt,
      LocalDateTime completedAt,
      String failureCode,
      String runStatus,
      String settlementStatus,
      LocalDateTime snapshotFixedAt,
      long settlementDurationSeconds,
      Long totalIssuedUnits,
      Long platformUnitSeconds,
      BigDecimal platformAllocatedPnlKrw,
      BigDecimal allocationFactor,
      Long platformAmountKrw,
      Long roundingRemainderKrw,
      Long distributableIncomeKrw,
      BigDecimal recordedPaidTotalKrw,
      long totalRecipients,
      long paidRecipients,
      long failedRecipients,
      long skippedRecipients,
      BigDecimal totalScheduledAmountKrw,
      BigDecimal totalPaidAmountKrw,
      BigDecimal userUnitSeconds,
      BigDecimal fundedAmountKrw,
      BigDecimal businessPaidAmountKrw,
      String latestFailureCode) {}
}

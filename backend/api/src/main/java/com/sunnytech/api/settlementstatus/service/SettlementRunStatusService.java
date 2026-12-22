package com.sunnytech.api.settlementstatus.service;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.settlementstatus.dto.SettlementRunStatusResponse;
import com.sunnytech.api.settlementstatus.repository.SettlementRunStatusMapper;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SettlementRunStatusService {
  private static final ZoneOffset KST = ZoneOffset.ofHours(9);

  private final SettlementRunStatusMapper mapper;

  public SettlementRunStatusService(SettlementRunStatusMapper mapper) {
    this.mapper = mapper;
  }

  @Transactional(readOnly = true)
  public SettlementRunStatusResponse read(long runId) {
    var run = mapper.findRun(runId);
    if (run == null) {
      throw new BusinessException(ErrorCode.RUN_NOT_FOUND);
    }
    boolean fixed = run.snapshotFixedAt() != null;
    return new SettlementRunStatusResponse(
        run.settlementId(),
        run.runId(),
        run.plantId(),
        YearMonth.from(run.settlementMonth()),
        fixed ? run.totalRecipients() : null,
        fixed ? run.paidRecipients() : null,
        fixed ? run.failedRecipients() : null,
        fixed ? run.totalRecipients() - run.paidRecipients() - run.failedRecipients() : null,
        fixed ? run.totalScheduledAmountKrw() : null,
        fixed ? run.totalPaidAmountKrw() : null,
        fixed ? run.distributableIncomeKrw() : null,
        fixed ? run.fundedAmountKrw().subtract(run.businessPaidAmountKrw()) : null,
        inKst(run.startedAt()),
        inKst(run.completedAt()),
        run.failureCode(),
        run.runStatus(),
        run.settlementStatus(),
        fixed ? run.settlementDurationSeconds() : null,
        fixed ? run.totalIssuedUnits() : null,
        fixed ? run.platformUnitSeconds() : null,
        fixed ? run.userUnitSeconds() : null,
        fixed ? run.platformAllocatedPnlKrw() : null,
        fixed ? run.allocationFactor() : null,
        fixed ? run.platformAmountKrw() : null,
        fixed ? run.roundingRemainderKrw() : null,
        fixed ? run.skippedRecipients() : null,
        reconciliation(run));
  }

  private static String reconciliation(SettlementRunStatusMapper.Snapshot run) {
    if (run.recordedPaidTotalKrw().compareTo(run.totalPaidAmountKrw()) != 0) return "FAIL";
    return switch (run.settlementStatus()) {
      case "COMPLETED", "NO_DIVIDEND" -> "PASS";
      case "FAILED" -> "RECONCILIATION_FAILED".equals(run.latestFailureCode()) ? "FAIL" : null;
      default -> null;
    };
  }

  private static OffsetDateTime inKst(LocalDateTime utc) {
    return utc == null ? null : utc.atOffset(ZoneOffset.UTC).withOffsetSameInstant(KST);
  }
}

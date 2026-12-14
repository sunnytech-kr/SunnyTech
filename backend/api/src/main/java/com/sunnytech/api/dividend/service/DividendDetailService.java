package com.sunnytech.api.dividend.service;

import com.sunnytech.api.dividend.dto.DividendDetailResponse;
import com.sunnytech.api.dividend.repository.DividendDetailMapper;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DividendDetailService {
  private static final ZoneOffset KST = ZoneOffset.ofHours(9);
  private final DividendDetailMapper mapper;

  public DividendDetailService(DividendDetailMapper mapper) {
    this.mapper = mapper;
  }

  @Transactional(readOnly = true)
  public DividendDetailResponse read(long memberId, long dividendId) {
    var row = mapper.findOwnedSnapshot(memberId, dividendId);
    if (row == null) throw new BusinessException(ErrorCode.DIVIDEND_NOT_FOUND);
    if (row.generationKwh() == null || row.allocationFactor() == null) {
      throw new BusinessException(ErrorCode.DIVIDEND_DATA_INTEGRITY_ERROR);
    }
    return new DividendDetailResponse(
        DividendResponseInteger.id(row.dividendId()),
        DividendResponseInteger.id(row.settlementId()),
        DividendResponseInteger.id(row.plantId()),
        YearMonth.from(row.settlementMonth()),
        row.generationKwh(),
        integer(row.smpRevenueKrw(), -DividendResponseInteger.MAX),
        integer(row.recRevenueKrw(), 0),
        integer(row.operatingCostKrw(), 0),
        integer(row.distributableIncomeKrw(), 0),
        integer(row.totalIssuedUnits(), 1),
        integer(row.scheduledAmountKrw(), 0),
        row.paidAmountKrw() == null ? null : integer(row.paidAmountKrw(), 0),
        row.status(),
        kst(row.paidAt()),
        integer(row.holdingUnitSeconds(), 0),
        kst(row.periodStartAt()),
        kst(row.periodEndAt()),
        integer(row.settlementDurationSeconds(), 1),
        row.allocatedSmpRevenueKrw(),
        row.allocatedRecRevenueKrw(),
        row.allocatedOperatingCostKrw(),
        row.allocatedPnlKrw(),
        row.allocationFactor(),
        row.rawPnlNumerator(),
        row.rawPnlDenominator(),
        row.payoutNumerator(),
        row.payoutDenominator(),
        row.accountingAdjustmentKrw());
  }

  private static long integer(Long value, long minimum) {
    if (value == null || value < minimum) {
      throw new BusinessException(ErrorCode.DIVIDEND_DATA_INTEGRITY_ERROR);
    }
    return DividendResponseInteger.value(value);
  }

  private static OffsetDateTime kst(LocalDateTime utc) {
    return utc == null ? null : utc.atOffset(ZoneOffset.UTC).withOffsetSameInstant(KST);
  }
}

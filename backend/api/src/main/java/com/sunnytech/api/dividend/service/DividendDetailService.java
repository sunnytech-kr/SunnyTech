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
    return new DividendDetailResponse(
        row.dividendId(),
        row.settlementId(),
        row.plantId(),
        YearMonth.from(row.settlementMonth()),
        row.generationKwh(),
        row.smpRevenueKrw(),
        row.recRevenueKrw(),
        row.operatingCostKrw(),
        row.distributableIncomeKrw(),
        row.totalIssuedUnits(),
        row.scheduledAmountKrw(),
        row.paidAmountKrw(),
        row.status(),
        kst(row.paidAt()),
        row.holdingUnitSeconds(),
        kst(row.periodStartAt()),
        kst(row.periodEndAt()),
        row.settlementDurationSeconds(),
        row.allocatedSmpRevenueKrw(),
        row.allocatedRecRevenueKrw(),
        row.allocatedOperatingCostKrw(),
        row.allocatedPnlKrw(),
        row.allocationFactor());
  }

  private static OffsetDateTime kst(LocalDateTime utc) {
    return utc == null ? null : utc.atOffset(ZoneOffset.UTC).withOffsetSameInstant(KST);
  }
}

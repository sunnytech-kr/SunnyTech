package com.sunnytech.api.dividend.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface DividendDetailMapper {
  Detail findOwnedSnapshot(@Param("memberId") long memberId, @Param("dividendId") long dividendId);

  record Detail(
      long dividendId,
      long settlementId,
      long plantId,
      LocalDate settlementMonth,
      BigDecimal generationKwh,
      Long smpRevenueKrw,
      Long recRevenueKrw,
      Long operatingCostKrw,
      Long distributableIncomeKrw,
      Long totalIssuedUnits,
      long scheduledAmountKrw,
      Long paidAmountKrw,
      String status,
      LocalDateTime paidAt,
      long holdingUnitSeconds,
      LocalDateTime periodStartAt,
      LocalDateTime periodEndAt,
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
}

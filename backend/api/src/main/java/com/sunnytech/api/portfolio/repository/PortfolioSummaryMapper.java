package com.sunnytech.api.portfolio.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface PortfolioSummaryMapper {
  Snapshot findSnapshot(@Param("memberId") long memberId);

  record Snapshot(
      long initialCashKrw,
      long availableCashKrw,
      BigDecimal holdingsValueKrw,
      BigDecimal acquisitionCostKrw,
      long unpricedCount,
      BigDecimal paidDividendsKrw,
      BigDecimal realizedPnlKrw,
      LocalDateTime valuedAt) {}
}

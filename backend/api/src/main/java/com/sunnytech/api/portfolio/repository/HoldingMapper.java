package com.sunnytech.api.portfolio.repository;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface HoldingMapper {
  List<HoldingRow> findByMember(@Param("memberId") long memberId);

  record HoldingRow(
      long plantId,
      String plantName,
      long quantity,
      long acquisitionCostKrw,
      Long currentUnitPriceKrw,
      String priceVersion,
      boolean priceExpired,
      LocalDateTime priceValidUntilAt) {}
}

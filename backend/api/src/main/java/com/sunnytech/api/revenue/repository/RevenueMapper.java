package com.sunnytech.api.revenue.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface RevenueMapper {
  record MonthlyEnergy(
      int year, int month, long hours, long pricedHours, BigDecimal kwh, BigDecimal smp) {}

  record MonthlyRec(int year, int month, BigDecimal turnover, BigDecimal volume, int invalidDays) {}

  Optional<RevenueRepository.Plant> findPlant(@Param("plantId") long plantId);

  List<MonthlyEnergy> monthlyEnergy(
      @Param("plantId") long plantId,
      @Param("region") String region,
      @Param("start") LocalDateTime start,
      @Param("end") LocalDateTime end,
      @Param("issueMonthStart") LocalDateTime issueMonthStart,
      @Param("eligibleFrom") LocalDateTime eligibleFrom);

  List<MonthlyRec> monthlyRec(
      @Param("region") String region, @Param("start") LocalDate start, @Param("end") LocalDate end);
}

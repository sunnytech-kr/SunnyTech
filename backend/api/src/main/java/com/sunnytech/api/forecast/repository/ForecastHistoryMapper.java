package com.sunnytech.api.forecast.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ForecastHistoryMapper {
  record Total(
      int year,
      int month,
      long hours,
      long pricedHours,
      BigDecimal kwh,
      BigDecimal smpRevenue,
      BigDecimal turnover,
      BigDecimal volume,
      int recDays,
      int scheduledRecDays,
      int invalidDays) {}

  List<Total> totals(
      @Param("plantId") long plantId,
      @Param("end") LocalDateTime end,
      @Param("asOf") LocalDateTime asOf);
}

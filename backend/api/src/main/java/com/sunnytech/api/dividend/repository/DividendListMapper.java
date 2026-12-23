package com.sunnytech.api.dividend.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface DividendListMapper {
  record Filter(
      long memberId, Long plantId, LocalDate fromMonth, LocalDate toMonth, String status) {}

  record Row(
      long dividendId,
      long plantId,
      String plantName,
      LocalDate settlementMonth,
      long scheduledAmountKrw,
      Long paidAmountKrw,
      String status,
      LocalDateTime paidAt,
      long holdingUnitSeconds,
      LocalDateTime periodStartAt,
      LocalDateTime periodEndAt) {}

  long count(@Param("filter") Filter filter);

  record MonthlyTotal(int paidYear, int paidMonth, long paidAmountKrw, long paymentCount) {}

  List<MonthlyTotal> monthlyTotals(@Param("filter") Filter filter);

  List<Row> findPage(
      @Param("filter") Filter filter, @Param("offset") long offset, @Param("size") int size);
}

package com.sunnytech.api.issuance.repository;

import com.sunnytech.api.forecast.MonthlyIncome;
import com.sunnytech.api.global.GeneratedId;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface PlantIssuanceMapper {
  record Plant(
      Long targetPriceKrw,
      BigDecimal discountRatePct,
      LocalDate operationStartDate,
      LocalDate operationEndDate,
      LocalDateTime issuedAt) {}

  record Valuation(long id, Long valueKrw) {}

  Plant lockPlant(@Param("plantId") long plantId);

  Valuation findValuation(@Param("plantId") long plantId);

  List<MonthlyIncome> forecastMonths(@Param("valuationId") long valuationId);

  void saveDividend(@Param("valuationId") long valuationId, @Param("annual") long annual);

  void insertAccount(
      @Param("key") GeneratedId key,
      @Param("plantId") long plantId,
      @Param("kind") String kind,
      @Param("balance") long balance,
      @Param("now") LocalDateTime now);

  void insertHolding(
      @Param("plantId") long plantId,
      @Param("accountId") long accountId,
      @Param("units") long units,
      @Param("now") LocalDateTime now);

  void insertIssueEvent(
      @Param("key") GeneratedId key,
      @Param("plantId") long plantId,
      @Param("now") LocalDateTime now);

  void insertUnitEntry(
      @Param("eventId") long eventId,
      @Param("plantId") long plantId,
      @Param("accountId") long accountId,
      @Param("units") long units,
      @Param("now") LocalDateTime now);

  void insertFundingEvent(
      @Param("key") GeneratedId key,
      @Param("accountId") long accountId,
      @Param("now") LocalDateTime now);

  void insertCashEntry(
      @Param("eventId") long eventId,
      @Param("accountId") long accountId,
      @Param("amount") long amount,
      @Param("now") LocalDateTime now);

  void insertPrice(
      @Param("plantId") long plantId,
      @Param("valuationId") long valuationId,
      @Param("price") long price,
      @Param("now") LocalDateTime now,
      @Param("expiry") LocalDateTime expiry);

  void markIssued(
      @Param("plantId") long plantId, @Param("units") long units, @Param("now") LocalDateTime now);
}

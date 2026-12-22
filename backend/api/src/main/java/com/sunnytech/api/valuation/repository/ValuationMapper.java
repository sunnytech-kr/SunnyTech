package com.sunnytech.api.valuation.repository;

import com.sunnytech.api.global.GeneratedId;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ValuationMapper {
  record Plant(
      long id,
      BigDecimal rate,
      BigDecimal weight,
      Long cost,
      LocalDate start,
      LocalDate end,
      LocalDateTime issued,
      Long units,
      String version,
      String marketRegion,
      LocalDateTime updated) {}

  record Price(long amount, String status, LocalDateTime effectiveAt) {}

  record Saved(
      long id,
      String analysisStatus,
      boolean issued,
      Long previous,
      Long price,
      String version,
      long value,
      BigDecimal rate,
      BigDecimal years,
      LocalDate dataAsOf,
      LocalDateTime valuedAt) {}

  record Prediction(
      long plantId,
      LocalDateTime now,
      LocalDate dataAsOf,
      LocalDate month,
      String model,
      String hash,
      String inputs,
      String assumptions,
      String warnings) {}

  record Estimate(
      long plantId,
      long forecastId,
      long value,
      BigDecimal rate,
      BigDecimal years,
      Long dividend,
      String risk,
      String assumptions,
      LocalDateTime now) {}

  record NewPrice(
      long plantId,
      long valuationId,
      String version,
      long amount,
      String status,
      LocalDateTime now,
      LocalDateTime expiry) {}

  List<Long> duePlantIds(
      @Param("now") LocalDateTime now,
      @Param("deadline") LocalDateTime deadline,
      @Param("start") LocalDateTime start,
      @Param("end") LocalDateTime end,
      @Param("today") LocalDate today);

  Plant find(@Param("id") long id, @Param("lock") boolean lock);

  Price price(@Param("id") long id, @Param("version") String version);

  Saved latest(
      @Param("id") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

  void insertForecast(@Param("key") GeneratedId key, @Param("f") Prediction prediction);

  void insertMonth(
      @Param("id") long id,
      @Param("month") LocalDate month,
      @Param("generation") BigDecimal generation,
      @Param("smp") BigDecimal smp,
      @Param("rec") BigDecimal rec);

  void insertValuation(@Param("key") GeneratedId key, @Param("v") Estimate estimate);

  void insertPrice(NewPrice price);

  void activate(NewPrice price);
}

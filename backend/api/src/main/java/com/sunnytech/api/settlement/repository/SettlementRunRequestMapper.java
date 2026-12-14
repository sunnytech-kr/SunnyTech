package com.sunnytech.api.settlement.repository;

import com.sunnytech.api.global.GeneratedId;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SettlementRunRequestMapper {
  record Plant(LocalDateTime issuedAt, String region, BigDecimal recWeight, Long monthlyCostKrw) {}

  record Settlement(
      long id, LocalDateTime startAt, LocalDateTime endAt, String status, LocalDateTime fixedAt) {}

  record Run(
      long id, String status, String activeKey, Long jobExecutionId, LocalDateTime startedAt) {}

  record Coverage(
      long generationHours,
      long smpHours,
      BigDecimal generationKwh,
      long recDays,
      BigDecimal recVolume) {}

  Plant lockPlant(@Param("plantId") long plantId);

  LocalDateTime currentUtcTime();

  Settlement lockSettlement(@Param("plantId") long plantId, @Param("month") LocalDate month);

  long findCutoffSequence(@Param("plantId") long plantId, @Param("endAt") LocalDateTime endAt);

  void insertSettlement(
      @Param("id") GeneratedId id,
      @Param("plantId") long plantId,
      @Param("month") LocalDate month,
      @Param("startAt") LocalDateTime startAt,
      @Param("endAt") LocalDateTime endAt,
      @Param("seconds") long seconds,
      @Param("cutoff") long cutoff,
      @Param("now") LocalDateTime now);

  Run latestRun(@Param("settlementId") long settlementId);

  Coverage coverage(
      @Param("plantId") long plantId,
      @Param("region") String region,
      @Param("fromHour") LocalDateTime fromHour,
      @Param("toHour") LocalDateTime toHour,
      @Param("fromDay") LocalDate fromDay,
      @Param("toDay") LocalDate toDay);

  void waitForData(@Param("settlementId") long settlementId, @Param("sources") String sources);

  void updatePeriodStart(
      @Param("settlementId") long settlementId,
      @Param("startAt") LocalDateTime startAt,
      @Param("seconds") long seconds);

  void markNoDividend(
      @Param("settlementId") long settlementId,
      @Param("startAt") LocalDateTime startAt,
      @Param("now") LocalDateTime now);

  void markProcessing(@Param("settlementId") long settlementId);

  void enqueue(
      @Param("id") GeneratedId id,
      @Param("memberId") long memberId,
      @Param("settlementId") long settlementId,
      @Param("activeKey") String activeKey,
      @Param("now") LocalDateTime now);
}

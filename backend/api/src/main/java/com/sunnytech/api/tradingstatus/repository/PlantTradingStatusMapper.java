package com.sunnytech.api.tradingstatus.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface PlantTradingStatusMapper {
  record Plant(
      String currentVersion,
      LocalDate operationStartDate,
      LocalDate operationEndDate,
      LocalDateTime issuedAt,
      LocalDateTime updatedAt,
      String adminTradingStatus,
      LocalDateTime adminStatusUpdatedAt) {}

  record Price(
      String version,
      long valuationId,
      long unitPriceKrw,
      String tradingStatus,
      LocalDateTime effectiveAt,
      LocalDateTime validUntilAt) {}

  Plant lockPlant(@Param("plantId") long plantId);

  Price findPrice(@Param("plantId") long plantId, @Param("version") String version);

  int initAdminStatus(
      @Param("plantId") long plantId,
      @Param("status") String status,
      @Param("initialUpdatedAt") LocalDateTime initialUpdatedAt);

  void insertHistory(
      @Param("plantId") long plantId,
      @Param("version") String version,
      @Param("previousStatus") String previousStatus,
      @Param("status") String status,
      @Param("reason") String reason,
      @Param("now") LocalDateTime now);

  int updateAdminStatus(
      @Param("plantId") long plantId,
      @Param("status") String status,
      @Param("now") LocalDateTime now);
}

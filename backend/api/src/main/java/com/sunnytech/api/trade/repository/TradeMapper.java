package com.sunnytech.api.trade.repository;

import com.sunnytech.api.global.GeneratedId;
import com.sunnytech.api.trade.dto.TradeRequest.Side;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface TradeMapper {
  Trade findTrade(@Param("memberId") long memberId, @Param("key") String key);

  Plant lockPlant(@Param("plantId") long plantId);

  Price findPrice(@Param("plantId") long plantId, @Param("version") String version);

  List<Long> findAccountIds(@Param("memberId") long memberId, @Param("plantId") long plantId);

  Account lockAccount(@Param("accountId") long accountId);

  Holding lockHolding(@Param("plantId") long plantId, @Param("accountId") long accountId);

  LocalDateTime currentUtcTime();

  LocalDateTime previousExecution(@Param("plantId") long plantId, @Param("seq") long seq);

  LocalDateTime latestSettlementCutoff(@Param("plantId") long plantId);

  void insertTrade(
      @Param("id") GeneratedId id, @Param("trade") Trade trade, @Param("key") String key);

  void setTradeSequence(
      @Param("plantId") long plantId, @Param("seq") long seq, @Param("now") LocalDateTime now);

  void setBalance(
      @Param("accountId") long accountId,
      @Param("balance") long balance,
      @Param("now") LocalDateTime now);

  void insertHolding(
      @Param("plantId") long plantId,
      @Param("accountId") long accountId,
      @Param("quantity") long quantity,
      @Param("cost") long cost,
      @Param("now") LocalDateTime now);

  void setHolding(
      @Param("plantId") long plantId,
      @Param("accountId") long accountId,
      @Param("quantity") long quantity,
      @Param("cost") long cost,
      @Param("now") LocalDateTime now);

  void insertEvent(
      @Param("id") GeneratedId id,
      @Param("tradeId") long tradeId,
      @Param("side") Side side,
      @Param("now") LocalDateTime now);

  void insertCashEntry(
      @Param("eventId") long eventId,
      @Param("accountId") long accountId,
      @Param("delta") long delta,
      @Param("balance") long balance,
      @Param("now") LocalDateTime now);

  void insertUnitEntry(
      @Param("eventId") long eventId,
      @Param("accountId") long accountId,
      @Param("plantId") long plantId,
      @Param("delta") long delta,
      @Param("quantity") long quantity,
      @Param("now") LocalDateTime now);

  record Plant(
      String currentVersion,
      long lastTradeSeq,
      LocalDateTime issuedAt,
      String adminStatus,
      LocalDate operationStartDate,
      LocalDate operationEndDate) {}

  record Price(
      long unitPriceKrw,
      String tradingStatus,
      LocalDateTime effectiveAt,
      LocalDateTime validUntilAt) {}

  record Account(long id, String kind, long balanceKrw) {}

  record Holding(long quantity, long acquisitionCostKrw) {}

  record Trade(
      long id,
      long memberId,
      long accountId,
      long plantId,
      String priceVersion,
      long tradeSeq,
      String requestHash,
      Side side,
      long quantity,
      long unitPriceKrw,
      long amountKrw,
      long acquisitionCostKrw,
      long realizedPnlKrw,
      long remainingCashKrw,
      long holdingQuantity,
      LocalDateTime executedAt) {}
}

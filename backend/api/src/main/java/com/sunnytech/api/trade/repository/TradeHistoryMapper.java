package com.sunnytech.api.trade.repository;

import com.sunnytech.api.global.history.HistoryQuery;
import com.sunnytech.api.trade.dto.TradeRequest.Side;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface TradeHistoryMapper {
  long countByMember(
      @Param("memberId") long memberId,
      @Param("plantId") Long plantId,
      @Param("side") Side side,
      @Param("query") HistoryQuery query);

  List<TradeRow> findByMember(
      @Param("memberId") long memberId,
      @Param("plantId") Long plantId,
      @Param("side") Side side,
      @Param("query") HistoryQuery query);

  record TradeRow(
      long tradeId,
      long tradeSeq,
      long plantId,
      String plantName,
      Side side,
      long quantity,
      long unitPriceKrw,
      long amountKrw,
      long acquisitionCostKrw,
      long realizedPnlKrw,
      String priceVersion,
      LocalDateTime executedAt) {}
}

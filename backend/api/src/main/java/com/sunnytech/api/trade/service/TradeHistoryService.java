package com.sunnytech.api.trade.service;

import com.sunnytech.api.global.history.HistoryQuery;
import com.sunnytech.api.global.history.PageResponse;
import com.sunnytech.api.trade.dto.TradeHistoryItem;
import com.sunnytech.api.trade.dto.TradeRequest.Side;
import com.sunnytech.api.trade.repository.TradeHistoryMapper;
import com.sunnytech.api.trade.repository.TradeHistoryMapper.TradeRow;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TradeHistoryService {
  private final TradeHistoryMapper mapper;

  TradeHistoryService(TradeHistoryMapper mapper) {
    this.mapper = mapper;
  }

  @Transactional(readOnly = true)
  public PageResponse<TradeHistoryItem> findForMember(
      long memberId, Long plantId, Side side, HistoryQuery query) {
    long total = mapper.countByMember(memberId, plantId, side, query);
    if (query.offset() >= total) {
      return query.result(List.of(), total);
    }
    var items =
        mapper.findByMember(memberId, plantId, side, query).stream()
            .map(TradeHistoryService::toItem)
            .toList();
    return query.result(items, total);
  }

  private static TradeHistoryItem toItem(TradeRow row) {
    return new TradeHistoryItem(
        row.tradeId(),
        row.tradeSeq(),
        row.plantId(),
        row.plantName(),
        row.side(),
        row.quantity(),
        row.unitPriceKrw(),
        row.amountKrw(),
        row.acquisitionCostKrw(),
        row.side() == Side.BUY ? null : row.realizedPnlKrw(),
        row.priceVersion(),
        HistoryQuery.inKst(row.executedAt()));
  }
}

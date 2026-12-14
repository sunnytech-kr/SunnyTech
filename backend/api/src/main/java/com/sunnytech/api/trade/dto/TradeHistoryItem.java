package com.sunnytech.api.trade.dto;

import com.sunnytech.api.trade.dto.TradeRequest.Side;
import java.time.OffsetDateTime;

public record TradeHistoryItem(
    long tradeId,
    long tradeSeq,
    long plantId,
    String plantName,
    Side side,
    long quantity,
    long unitPriceKrw,
    long amountKrw,
    long acquisitionCostKrw,
    Long realizedPnlKrw,
    String priceVersion,
    OffsetDateTime executedAt) {}

package com.sunnytech.api.trade.dto;

import com.sunnytech.api.trade.dto.TradeRequest.Side;
import java.time.OffsetDateTime;

public record TradeResponse(
    long tradeId,
    long tradeSeq,
    long acquisitionCostKrw,
    long plantId,
    Side side,
    String status,
    OffsetDateTime executedAt,
    long quantity,
    long unitPriceKrw,
    long amountKrw,
    String priceVersion,
    long remainingCashKrw,
    long holdingQuantity,
    Long realizedPnlKrw) {}

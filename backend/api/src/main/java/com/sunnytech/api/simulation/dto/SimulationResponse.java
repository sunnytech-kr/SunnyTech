package com.sunnytech.api.simulation.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

public record SimulationResponse(
    long plantId,
    OffsetDateTime asOf,
    OffsetDateTime forecastAsOf,
    long currentUnitPriceKrw,
    String priceVersion,
    long quantity,
    long requestedInvestmentAmountKrw,
    long investedAmountKrw,
    long unusedAmountKrw,
    int holdingMonths,
    OffsetDateTime holdingStartAt,
    OffsetDateTime holdingEndAt,
    String estimatedDividendMethod,
    long assumedSellPriceKrw,
    long estimatedDividendKrw,
    long estimatedTradingPnlKrw,
    long estimatedTotalPnlKrw,
    BigDecimal estimatedReturnPct,
    long estimatedProceedsKrw,
    Boolean affordable,
    boolean stockAvailable,
    String dataType,
    List<String> warnings) {}

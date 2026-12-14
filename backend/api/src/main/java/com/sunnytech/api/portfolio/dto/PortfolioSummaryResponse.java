package com.sunnytech.api.portfolio.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record PortfolioSummaryResponse(
    long memberId,
    long initialCashKrw,
    long availableCashKrw,
    BigDecimal totalHoldingValueKrw,
    BigDecimal totalAssetsKrw,
    BigDecimal paidDividendsKrw,
    BigDecimal realizedPnlKrw,
    BigDecimal unrealizedPnlKrw,
    BigDecimal totalPnlKrw,
    BigDecimal totalReturnPct,
    OffsetDateTime valuedAt) {}

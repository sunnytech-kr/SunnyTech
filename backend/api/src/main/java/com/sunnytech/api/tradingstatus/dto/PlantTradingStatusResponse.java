package com.sunnytech.api.tradingstatus.dto;

import java.time.OffsetDateTime;

public record PlantTradingStatusResponse(
    long plantId,
    String priceVersion,
    String previousStatus,
    String status,
    boolean buyable,
    boolean redeemable,
    OffsetDateTime updatedAt) {}

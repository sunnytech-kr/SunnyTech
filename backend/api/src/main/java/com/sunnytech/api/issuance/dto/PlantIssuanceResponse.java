package com.sunnytech.api.issuance.dto;

import java.time.OffsetDateTime;

public record PlantIssuanceResponse(
    long plantId,
    long estimatedPlantValueKrw,
    long totalIssuedUnits,
    long availableUnits,
    long initialUnitPriceKrw,
    String priceVersion,
    String status,
    long initialRedemptionReserveKrw,
    long tradingAccountId,
    long businessAccountId,
    OffsetDateTime issuedAt) {}

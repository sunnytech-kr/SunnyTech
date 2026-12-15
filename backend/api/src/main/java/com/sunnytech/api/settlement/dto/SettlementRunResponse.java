package com.sunnytech.api.settlement.dto;

import java.util.List;

public record SettlementRunResponse(
    long settlementId,
    Long runId,
    long plantId,
    String settlementMonth,
    String runStatus,
    String settlementStatus,
    List<String> missingDataSources) {}

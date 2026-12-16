package com.sunnytech.api.generation.dto;

import com.sunnytech.api.generation.GenerationGranularity;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record GenerationResponse(
    long plantId,
    LocalDate from,
    LocalDate to,
    GenerationGranularity granularity,
    String unit,
    String dataType,
    String dataStatus,
    LocalDate dataAsOf,
    BigDecimal totalGenerationKwh,
    List<Item> items) {
  public record Item(String period, BigDecimal generationKwh, String dataStatus) {}
}

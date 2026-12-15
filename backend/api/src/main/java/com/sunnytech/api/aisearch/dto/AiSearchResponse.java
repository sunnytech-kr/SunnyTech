package com.sunnytech.api.aisearch.dto;

import com.sunnytech.api.plant.dto.PlantListResponse;
import java.math.BigDecimal;
import java.util.List;

public record AiSearchResponse(
    Conditions conditions,
    String sortBy,
    String sortDirection,
    List<Item> items,
    int page,
    int size,
    long totalElements,
    long totalPages,
    boolean hasNext) {
  public record Conditions(String region, BigDecimal minDividendYieldPct, String riskLevel) {}

  public record Item(
      long plantId,
      String name,
      String region,
      long unitPriceKrw,
      Long availableUnits,
      BigDecimal expectedAnnualDividendYieldPct,
      String status) {
    static Item from(PlantListResponse.Item item) {
      return new Item(
          item.plantId(),
          item.name(),
          item.region(),
          item.unitPriceKrw(),
          item.availableUnits(),
          item.expectedAnnualDividendYieldPct(),
          item.status());
    }
  }

  public static AiSearchResponse from(
      Conditions conditions, String sortBy, String direction, PlantListResponse result) {
    return new AiSearchResponse(
        conditions,
        sortBy,
        direction,
        result.items().stream().map(Item::from).toList(),
        result.page(),
        result.size(),
        result.totalElements(),
        result.totalPages(),
        result.hasNext());
  }
}

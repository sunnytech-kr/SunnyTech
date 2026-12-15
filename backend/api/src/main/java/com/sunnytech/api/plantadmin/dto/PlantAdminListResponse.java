package com.sunnytech.api.plantadmin.dto;

import java.util.List;

public record PlantAdminListResponse(
    List<Item> items,
    int page,
    int size,
    long totalElements,
    long totalPages,
    boolean hasNext,
    long issuedCount,
    long draftCount) {
  public record Item(
      long plantId,
      String name,
      boolean issued,
      Long totalUnits,
      Long availableUnits,
      Long unitPriceKrw,
      String status) {}
}

package com.sunnytech.api.plantadmin.dto;

import java.time.OffsetDateTime;

public final class PlantAdminResponse {
  private PlantAdminResponse() {}

  public record Created(long plantId, String status, OffsetDateTime createdAt) {}

  public record Updated(
      long plantId, String description, Long monthlyOperatingCostKrw, OffsetDateTime updatedAt) {}
}

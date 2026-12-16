package com.sunnytech.api.dataimport.dto;

import java.time.OffsetDateTime;

public final class ImportResponse {
  private ImportResponse() {}

  public record Accepted(
      long importId, String dataSource, String status, OffsetDateTime requestedAt) {}

  public record Result(
      long importId,
      String dataSource,
      String status,
      long totalRecords,
      long insertedRecords,
      long updatedRecords,
      long skippedRecords,
      long failedRecords,
      OffsetDateTime startedAt,
      OffsetDateTime completedAt,
      String failureCode) {}
}

package com.sunnytech.api.plant.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public class PlantDetailRepository {
  private final PlantDetailMapper mapper;

  PlantDetailRepository(PlantDetailMapper mapper) {
    this.mapper = mapper;
  }

  public Optional<Detail> find(long plantId) {
    return mapper.find(plantId);
  }

  public record Detail(
      long plantId,
      String name,
      String description,
      String region,
      String marketRegion,
      BigDecimal capacityKw,
      LocalDate operationStartDate,
      LocalDate operationEndDate,
      BigDecimal recWeight,
      Long monthlyOperatingCostKrw,
      Long unitPriceKrw,
      String priceVersion,
      Long totalUnits,
      Long availableUnits,
      Long annualDividendPerUnitKrw,
      String tradingStatus,
      LocalDateTime effectiveAt,
      LocalDateTime validUntilAt,
      String operationStatus,
      LocalDateTime dataAsOf,
      LocalDateTime issuedAt) {}
}

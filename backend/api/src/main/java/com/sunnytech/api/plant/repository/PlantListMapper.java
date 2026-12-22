package com.sunnytech.api.plant.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface PlantListMapper {
  record Filter(
      String keyword,
      List<String> regions,
      BigDecimal minimum,
      String riskLevel,
      String sortBy,
      boolean descending,
      long offset,
      int size,
      LocalDateTime now) {}

  record Row(
      long plantId,
      String name,
      String region,
      BigDecimal capacityKw,
      long unitPriceKrw,
      Long totalUnits,
      Long availableUnits,
      BigDecimal annualYield,
      String riskLevel,
      String status,
      LocalDateTime dataAsOf) {}

  long count(Filter filter);

  List<Row> search(Filter filter);
}

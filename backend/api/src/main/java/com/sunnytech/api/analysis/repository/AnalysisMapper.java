package com.sunnytech.api.analysis.repository;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface AnalysisMapper {
  record Row(
      long plantId,
      BigDecimal weight,
      BigDecimal cost,
      BigDecimal issued,
      String version,
      BigDecimal price,
      Long valuationId,
      BigDecimal value,
      BigDecimal discount,
      BigDecimal annualDividend,
      String risk,
      LocalDateTime asOf,
      LocalDate dataAsOf,
      LocalDate startMonth,
      String model,
      String warnings,
      LocalDate month,
      BigDecimal generation,
      BigDecimal smp,
      BigDecimal rec) {}

  List<Row> latest(@Param("plantId") long plantId);

  int cacheRisk(@Param("id") long id, @Param("risk") String risk, @Param("json") String json);
}

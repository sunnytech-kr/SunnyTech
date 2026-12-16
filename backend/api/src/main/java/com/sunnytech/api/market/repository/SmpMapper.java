package com.sunnytech.api.market.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface SmpMapper {
  record Point(LocalDateTime hourAt, BigDecimal price, String dataStatus, String region) {}

  @Select(
      """
SELECT hour_at AS hourAt,price_krw_per_kwh AS price,data_status AS dataStatus,market_region AS region
FROM smp_hourly WHERE market_region IN (#{region},#{alias}) AND hour_at >= #{start} AND hour_at < #{end}
ORDER BY hour_at
""")
  List<Point> points(
      @Param("region") String region,
      @Param("alias") String alias,
      @Param("start") LocalDateTime start,
      @Param("end") LocalDateTime end);
}

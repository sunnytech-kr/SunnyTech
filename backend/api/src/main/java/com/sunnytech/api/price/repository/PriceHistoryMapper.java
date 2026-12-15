package com.sunnytech.api.price.repository;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface PriceHistoryMapper {
  record Version(
      LocalDateTime valuedAt,
      long unitPriceKrw,
      String priceVersion,
      LocalDateTime effectiveAt,
      LocalDateTime validUntilAt,
      String tradingStatus) {}

  @Select("SELECT COUNT(*) FROM plant WHERE id = #{id}")
  int countPlant(@Param("id") long id);

  @Select(
      """
      SELECT v.valued_at AS valuedAt, pp.unit_price_krw AS unitPriceKrw, pp.version AS priceVersion,
             pp.effective_at AS effectiveAt, pp.valid_until_at AS validUntilAt,
             pp.trading_status AS tradingStatus
      FROM plant_price pp JOIN valuation v ON v.id=pp.valuation_id AND v.plant_id=pp.plant_id
      WHERE pp.plant_id=#{id} AND pp.effective_at >= #{start} AND pp.effective_at < #{end}
      ORDER BY pp.effective_at, pp.version
      """)
  List<Version> versions(
      @Param("id") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);
}

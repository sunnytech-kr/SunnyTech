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

  // A price refresh inherits prior admin intent. Same-time changes follow the price in ID order.
  @Select(
      """
      SELECT valuedAt, unitPriceKrw, priceVersion, effectiveAt, validUntilAt, tradingStatus
      FROM (
        SELECT v.valued_at AS valuedAt, pp.unit_price_krw AS unitPriceKrw,
               pp.version AS priceVersion, pp.effective_at AS effectiveAt,
               pp.valid_until_at AS validUntilAt, 0 AS eventId,
               CASE WHEN pp.trading_status IN ('ACTIVE', 'SUSPENDED') THEN
                 COALESCE((SELECT h.status FROM plant_trading_status_history h
                           WHERE h.plant_id = pp.plant_id AND h.changed_at < pp.effective_at
                           ORDER BY h.changed_at DESC, h.id DESC LIMIT 1), pp.trading_status)
                 ELSE pp.trading_status END AS tradingStatus
        FROM plant_price pp
        JOIN valuation v ON v.id = pp.valuation_id AND v.plant_id = pp.plant_id
        WHERE pp.plant_id = #{id} AND pp.effective_at >= #{start} AND pp.effective_at < #{end}
        UNION ALL
        SELECT v.valued_at, pp.unit_price_krw, pp.version, h.changed_at,
               pp.valid_until_at, h.id, h.status
        FROM plant_trading_status_history h
        JOIN plant_price pp ON pp.plant_id = h.plant_id AND pp.version = h.price_version
        JOIN valuation v ON v.id = pp.valuation_id AND v.plant_id = pp.plant_id
        WHERE h.plant_id = #{id} AND h.changed_at >= #{start} AND h.changed_at < #{end}
      ) events
      ORDER BY effectiveAt, eventId, priceVersion
      """)
  List<Version> versions(
      @Param("id") long id, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);
}

package com.sunnytech.api.market.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface RecMapper {
  record Point(LocalDate tradeDate, BigDecimal price, Long volume, String dataStatus) {}

  @Select(
      """
SELECT trade_date AS tradeDate,average_price_krw AS price,trade_volume AS volume,data_status AS dataStatus
FROM rec_daily WHERE market_region = 'NATIONAL' AND trade_date >= #{start} AND trade_date < #{end}
ORDER BY trade_date
""")
  List<Point> points(@Param("start") LocalDate start, @Param("end") LocalDate end);
}

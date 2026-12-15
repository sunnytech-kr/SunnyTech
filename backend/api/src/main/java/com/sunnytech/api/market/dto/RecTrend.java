package com.sunnytech.api.market.dto;

import java.math.BigDecimal;
import java.util.List;

public record RecTrend(
    String region,
    String unit,
    String granularity,
    String aggregationMethod,
    String dataType,
    List<Item> items) {
  public record Item(
      String period,
      BigDecimal priceKrwPerRec,
      Long tradeVolume,
      int tradingDays,
      String dataStatus) {}
}

package com.sunnytech.api.market.dto;

import java.math.BigDecimal;
import java.util.List;

public record SmpTrend(
    String region,
    String unit,
    String granularity,
    String aggregationMethod,
    String dataType,
    List<Item> items) {
  public record Item(String period, BigDecimal priceKrwPerKwh, String dataStatus) {}
}

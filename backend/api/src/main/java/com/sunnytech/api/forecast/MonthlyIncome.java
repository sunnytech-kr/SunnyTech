package com.sunnytech.api.forecast;

import java.math.BigDecimal;
import java.math.RoundingMode;

public record MonthlyIncome(
    BigDecimal generation, BigDecimal smp, BigDecimal rec, BigDecimal weight, BigDecimal cost) {
  public BigDecimal powerRevenue() {
    return generation.multiply(smp);
  }

  public BigDecimal certificateRevenue() {
    return generation.movePointLeft(3).multiply(weight).multiply(rec);
  }

  public BigDecimal distributable() {
    return powerRevenue().add(certificateRevenue()).subtract(cost).max(BigDecimal.ZERO);
  }

  // Round each month's account share only after multiplying by the entire position.
  public BigDecimal dividend(BigDecimal issued, BigDecimal units) {
    return distributable().multiply(units).divide(issued, 0, RoundingMode.DOWN);
  }
}

package com.sunnytech.api.valuation.service;

import com.sunnytech.api.forecast.service.ForecastService.Month;
import com.sunnytech.api.valuation.repository.ValuationMapper.Plant;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;

record DiscountedCashFlow(
    long value, BigDecimal remainingYears, Long annualDividend, BigDecimal monthlyRate) {
  private static final MathContext MC = MathContext.DECIMAL128;

  static DiscountedCashFlow calculate(Plant plant, LocalDate today, List<Month> months) {
    // Each month-end flow repeats every 12 months. Include only active KST calendar days.
    var cycle =
        months.stream()
            .map(
                m -> {
                  var smp = m.generationKwh().multiply(m.smpPrice());
                  var rec =
                      m.generationKwh()
                          .movePointLeft(3)
                          .multiply(plant.weight())
                          .multiply(m.recPrice());
                  return smp.add(rec).subtract(BigDecimal.valueOf(plant.cost()));
                })
            .toList();
    var factor = monthlyFactor(plant.rate());
    var discount = BigDecimal.ONE;
    var present = BigDecimal.ZERO;

    var start = YearMonth.from(today);
    var first = today.isAfter(plant.start()) ? today : plant.start();
    long count = ChronoUnit.MONTHS.between(start, YearMonth.from(plant.end())) + 1;
    for (int i = 0; i < count; i++) {
      var month = start.plusMonths(i);
      discount = discount.multiply(factor, MC);
      if (month.atEndOfMonth().isBefore(first)) continue;
      int from = month.equals(YearMonth.from(first)) ? first.getDayOfMonth() : 1;
      int to =
          month.equals(YearMonth.from(plant.end()))
              ? plant.end().getDayOfMonth()
              : month.lengthOfMonth();
      var net =
          cycle
              .get(i % 12)
              .multiply(BigDecimal.valueOf(to - from + 1))
              .divide(BigDecimal.valueOf(month.lengthOfMonth()), MC);
      present = present.add(net.divide(discount, MC));
    }
    var years =
        BigDecimal.valueOf(ChronoUnit.DAYS.between(today, plant.end()) + 1)
            .divide(new BigDecimal("365.25"), 6, RoundingMode.HALF_UP);
    // Match analysis: one unit held for the full 12 forecast months, rounding each payout.
    Long dividend =
        plant.issued() == null
            ? null
            : cycle.stream()
                .map(
                    net ->
                        net.max(BigDecimal.ZERO)
                            .divide(BigDecimal.valueOf(plant.units()), 0, RoundingMode.DOWN))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .longValueExact();
    return new DiscountedCashFlow(
        present.setScale(0, RoundingMode.FLOOR).longValueExact(),
        years,
        dividend,
        factor.subtract(BigDecimal.ONE));
  }

  // Refine the twelfth root at decimal precision so a binary approximation never prices units.
  private static BigDecimal monthlyFactor(BigDecimal annualPct) {
    var annual = annualPct.movePointLeft(2).add(BigDecimal.ONE);
    var root = BigDecimal.valueOf(StrictMath.pow(annual.doubleValue(), 1.0 / 12));
    for (int n = 0; n < 3; n++)
      root =
          root.multiply(BigDecimal.valueOf(11))
              .add(annual.divide(root.pow(11, MC), MC))
              .divide(BigDecimal.valueOf(12), MC);
    return root;
  }
}

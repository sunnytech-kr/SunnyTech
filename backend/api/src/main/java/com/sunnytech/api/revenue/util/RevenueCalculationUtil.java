package com.sunnytech.api.revenue.util;

import com.sunnytech.api.revenue.dto.RevenueResponse;
import com.sunnytech.api.revenue.repository.RevenueRepository.Energy;
import com.sunnytech.api.revenue.repository.RevenueRepository.Plant;
import com.sunnytech.api.revenue.repository.RevenueRepository.Rec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;

/** Pure monthly revenue calculations; no database access or state changes. */
public final class RevenueCalculationUtil {
  private RevenueCalculationUtil() {}

  public static RevenueResponse.Item calculate(
      YearMonth month,
      Plant plant,
      long hours,
      long fullHours,
      boolean issued,
      Energy energy,
      Rec rec) {
    boolean full = hours > 0 && energy.hours() == hours;
    BigDecimal kwh = full ? energy.kwh() : null;
    BigDecimal rawSmp = full && energy.pricedHours() == hours ? energy.smp() : null;
    BigDecimal weightedSmp =
        rawSmp != null && kwh.signum() > 0 ? rawSmp.divide(kwh, 9, RoundingMode.HALF_UP) : null;
    BigDecimal smp = rawSmp == null ? null : rawSmp.setScale(0, RoundingMode.HALF_UP);
    BigDecimal quantity =
        kwh != null && plant.weight() != null
            ? kwh.movePointLeft(3).multiply(plant.weight())
            : null;
    BigDecimal recPrice = recPrice(rec);
    // Multiply before dividing so rounding the displayed price cannot alter revenue.
    BigDecimal recRevenue =
        quantity != null && recPrice != null
            ? quantity.multiply(rec.turnover()).divide(rec.volume(), 0, RoundingMode.HALF_UP)
            : null;
    BigDecimal total = smp != null && recRevenue != null ? smp.add(recRevenue) : null;
    BigDecimal cost =
        plant.cost() == null
            ? null
            : plant
                .cost()
                .multiply(BigDecimal.valueOf(hours))
                .divide(BigDecimal.valueOf(fullHours), 0, RoundingMode.HALF_UP);
    BigDecimal pnl = total != null && cost != null ? total.subtract(cost) : null;
    String status =
        pnl != null
            ? "COMPLETE"
            : (energy.hours() > 0 || recPrice != null ? "PARTIAL" : "UNAVAILABLE");
    return new RevenueResponse.Item(
        month,
        kwh,
        weightedSmp,
        smp,
        quantity,
        recPrice,
        recRevenue,
        total,
        cost,
        pnl,
        pnl == null ? null : pnl.max(BigDecimal.ZERO),
        status,
        issued && pnl != null);
  }

  private static BigDecimal recPrice(Rec rec) {
    return rec != null
            && rec.invalidDays() == 0
            && rec.volume() != null
            && rec.volume().signum() > 0
        ? rec.turnover().divide(rec.volume(), 9, RoundingMode.HALF_UP)
        : null;
  }
}

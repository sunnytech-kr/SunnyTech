package com.sunnytech.batch.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sunnytech.batch.settlement.SettlementCalculation.Change;
import com.sunnytech.batch.settlement.SettlementCalculation.Rate;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SettlementCalculationPrecisionTest {
  @Test
  void monthlySmpRoundingDoesNotIncreaseAnHourlyEntitlement() {
    var start = LocalDateTime.of(2026, 11, 1, 0, 0);
    var secondHour = start.plusHours(1);
    var result =
        new SettlementCalculation()
            .calculate(
                start,
                secondHour.plusHours(1),
                30 * 86_400L,
                2,
                1,
                0,
                BigDecimal.ZERO,
                new SettlementCalculation.RecMarket(BigDecimal.ZERO, 0),
                Map.of(
                    start, new Rate(BigDecimal.ONE, new BigDecimal("0.99")),
                    secondHour, new Rate(BigDecimal.ONE, new BigDecimal("0.52"))),
                List.of(
                    new Change(start, 1, 1, 1),
                    new Change(start, 1, 2, -1),
                    new Change(secondHour, 2, 1, -1),
                    new Change(secondHour, 2, 2, 1)));

    assertEquals(2, result.smp());
    assertEquals(0, new BigDecimal("0.99").compareTo(result.users().get(0).smp()));
    assertEquals(0, result.users().get(0).scheduled());
    assertEquals(0, result.platformAmount());
    assertEquals(2, result.remainder());
    assertEquals(
        0,
        BigDecimal.valueOf(2).compareTo(result.users().get(0).smp().add(result.platform().smp())));
  }

  @Test
  void tradeAfterTheHourDoesNotReceiveAWholeHoursWorthOfSmp() {
    var start = LocalDateTime.of(2026, 11, 1, 0, 0);
    var tradeTime = start.plusNanos(1_000);
    var result =
        new SettlementCalculation()
            .calculate(
                start,
                start.plusHours(1),
                30 * 86_400L,
                2,
                1,
                0,
                BigDecimal.ZERO,
                new SettlementCalculation.RecMarket(BigDecimal.ZERO, 0),
                Map.of(start, new Rate(BigDecimal.ONE, BigDecimal.ONE)),
                List.of(new Change(tradeTime, 1, 1, 1), new Change(tradeTime, 1, 2, -1)));

    assertEquals(0, result.users().get(0).scheduled());
    assertEquals(0, result.platformAmount());
    assertEquals(1, result.remainder());
    assertEquals(3600, result.users().get(0).unitSeconds() + result.platform().unitSeconds());
  }

  @Test
  void threeOneThirdSharesPayOneWonAfterMonthlyAggregation() {
    var hour = LocalDateTime.of(2026, 11, 1, 0, 0);
    var start = hour.plusMinutes(40);
    var result =
        new SettlementCalculation()
            .calculate(
                start,
                hour.plusHours(3),
                30 * 86_400L,
                2,
                3,
                0,
                BigDecimal.ZERO,
                new SettlementCalculation.RecMarket(BigDecimal.ZERO, 0),
                Map.of(
                    hour,
                    new Rate(BigDecimal.valueOf(3), BigDecimal.ONE),
                    hour.plusHours(1),
                    new Rate(BigDecimal.ONE, BigDecimal.ONE),
                    hour.plusHours(2),
                    new Rate(BigDecimal.ONE, BigDecimal.ONE)),
                List.of(new Change(start, 1, 1, 1), new Change(start, 1, 2, -1)));

    assertEquals(1, result.users().get(0).scheduled());
    assertEquals(2, result.platformAmount());
    assertEquals(0, result.remainder());
    assertEquals(
        0,
        BigDecimal.valueOf(3).compareTo(result.users().get(0).smp().add(result.platform().smp())));
  }

  @Test
  void exactProportionalAdjustmentDoesNotRoundDownAnIntegralEntitlement() {
    var start = LocalDateTime.of(2026, 11, 1, 0, 0);
    var redemption = start.plusHours(6);
    var rates = new LinkedHashMap<LocalDateTime, Rate>();
    for (int hour = 0; hour < 6; hour++) {
      rates.put(start.plusHours(hour), new Rate(BigDecimal.ONE, BigDecimal.ONE));
    }
    rates.put(redemption, new Rate(BigDecimal.ONE, BigDecimal.valueOf(-3)));
    var result =
        new SettlementCalculation()
            .calculate(
                start,
                start.plusHours(7),
                30 * 86_400L,
                3,
                3,
                0,
                BigDecimal.ZERO,
                new SettlementCalculation.RecMarket(BigDecimal.ZERO, 0),
                rates,
                List.of(
                    new Change(start, 1, 1, 1),
                    new Change(start, 1, 3, -1),
                    new Change(start, 2, 2, 2),
                    new Change(start, 2, 3, -2),
                    new Change(redemption, 3, 1, -1),
                    new Change(redemption, 3, 3, 1),
                    new Change(redemption, 4, 2, -2),
                    new Change(redemption, 4, 3, 2)));

    assertEquals("2", result.users().get(0).rawPnl().numerator().toString());
    assertEquals("1", result.users().get(0).rawPnl().denominator().toString());
    assertEquals("1", result.users().get(0).payout().numerator().toString());
    assertEquals("1", result.users().get(0).payout().denominator().toString());
    assertEquals("-3", result.platform().rawPnl().numerator().toString());
    assertEquals("0", result.platform().payout().numerator().toString());
    assertEquals("1", result.platform().payout().denominator().toString());
    assertEquals(3, result.income());
    assertEquals(1, result.users().get(0).scheduled());
    assertEquals(2, result.users().get(1).scheduled());
    assertEquals(0, result.platformAmount());
    assertEquals(0, result.remainder());
  }
}

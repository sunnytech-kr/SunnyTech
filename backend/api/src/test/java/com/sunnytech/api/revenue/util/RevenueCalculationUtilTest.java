package com.sunnytech.api.revenue.util;

import static org.assertj.core.api.Assertions.assertThat;

import com.sunnytech.api.revenue.repository.RevenueRepository.Energy;
import com.sunnytech.api.revenue.repository.RevenueRepository.Plant;
import com.sunnytech.api.revenue.repository.RevenueRepository.Rec;
import java.math.BigDecimal;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;

class RevenueCalculationUtilTest {
  private static final YearMonth MONTH = YearMonth.of(2026, 8);
  private static final Plant PLANT = new Plant("LAND", BigDecimal.ONE, new BigDecimal("930"), null);

  @Test
  void recRevenueUsesUnroundedTurnoverAndVolume() {
    var result =
        RevenueCalculationUtil.calculate(
            MONTH,
            PLANT,
            1,
            1,
            true,
            new Energy(1, 1, new BigDecimal("3000000000000"), BigDecimal.ZERO),
            new Rec(BigDecimal.ONE, new BigDecimal("3"), 0));

    assertThat(result.recPriceKrwPerRec()).isEqualByComparingTo("0.333333333");
    assertThat(result.recRevenueKrw()).isEqualByComparingTo("1000000000");
  }

  @Test
  void partialMonthOperatingCostRoundsHalfUpOnce() {
    var result =
        RevenueCalculationUtil.calculate(
            MONTH,
            PLANT,
            2,
            744,
            true,
            new Energy(2, 2, new BigDecimal("400"), new BigDecimal("50000")),
            new Rec(new BigDecimal("7000"), new BigDecimal("4"), 0));

    assertThat(result.operatingCostKrw()).isEqualByComparingTo("3");
    assertThat(result.operatingPnlKrw()).isEqualByComparingTo("50697");
    assertThat(result.settlementEligible()).isTrue();
  }

  @Test
  void measuredZeroRetainsLossAndClampsDistributableIncome() {
    var result =
        RevenueCalculationUtil.calculate(
            MONTH,
            PLANT,
            2,
            744,
            true,
            new Energy(2, 2, BigDecimal.ZERO, BigDecimal.ZERO),
            new Rec(new BigDecimal("7000"), new BigDecimal("4"), 0));

    assertThat(result.generationKwh()).isEqualByComparingTo("0");
    assertThat(result.totalRevenueKrw()).isEqualByComparingTo("0");
    assertThat(result.smpWeightedAverageKrwPerKwh()).isNull();
    assertThat(result.operatingPnlKrw()).isEqualByComparingTo("-3");
    assertThat(result.distributableIncomeKrw()).isEqualByComparingTo("0");
    assertThat(result.dataStatus()).isEqualTo("COMPLETE");
  }

  @Test
  void absentObservationsRemainNullInsteadOfBecomingZero() {
    var result =
        RevenueCalculationUtil.calculate(
            MONTH, PLANT, 2, 744, true, new Energy(0, 0, null, null), null);

    assertThat(result.generationKwh()).isNull();
    assertThat(result.totalRevenueKrw()).isNull();
    assertThat(result.distributableIncomeKrw()).isNull();
    assertThat(result.dataStatus()).isEqualTo("UNAVAILABLE");
    assertThat(result.settlementEligible()).isFalse();
  }

  @Test
  void incompleteGenerationPreventsMonthlyRevenue() {
    var result =
        RevenueCalculationUtil.calculate(
            MONTH,
            PLANT,
            2,
            744,
            true,
            new Energy(1, 1, new BigDecimal("100"), new BigDecimal("5000")),
            new Rec(new BigDecimal("7000"), new BigDecimal("4"), 0));

    assertThat(result.generationKwh()).isNull();
    assertThat(result.totalRevenueKrw()).isNull();
    assertThat(result.dataStatus()).isEqualTo("PARTIAL");
    assertThat(result.settlementEligible()).isFalse();
  }

  @Test
  void invalidRecInputPreventsSettlementDespiteCompleteGeneration() {
    var result =
        RevenueCalculationUtil.calculate(
            MONTH,
            PLANT,
            2,
            744,
            true,
            new Energy(2, 2, new BigDecimal("400"), new BigDecimal("50000")),
            new Rec(new BigDecimal("7000"), new BigDecimal("4"), 1));

    assertThat(result.smpRevenueKrw()).isEqualByComparingTo("50000");
    assertThat(result.recPriceKrwPerRec()).isNull();
    assertThat(result.totalRevenueKrw()).isNull();
    assertThat(result.dataStatus()).isEqualTo("PARTIAL");
    assertThat(result.settlementEligible()).isFalse();
  }
}

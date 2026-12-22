package com.sunnytech.batch.settlement;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

/** Writes only the allocation snapshot, inside the caller's settlement transaction. */
final class DividendWriter {
  private static final String INSERT =
      """
      INSERT INTO dividend(settlement_id,account_id,holding_unit_seconds,allocated_smp_revenue_krw,
        allocated_rec_revenue_krw,allocated_operating_cost_krw,allocated_pnl_krw,
        scheduled_amount_krw,status,raw_pnl_numerator,raw_pnl_denominator,payout_numerator,
        payout_denominator,accounting_adjustment_krw)
      VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)
      """;

  private final JdbcTemplate jdbc;
  private final int batchSize;

  DividendWriter(JdbcTemplate jdbc, int batchSize) {
    if (batchSize < 1) {
      throw new IllegalArgumentException("settlement.dividend.batch-size must be positive");
    }
    this.jdbc = jdbc;
    this.batchSize = batchSize;
  }

  void write(long settlementId, List<SettlementCalculation.Allocation> allocations) {
    if (allocations.isEmpty()) {
      return;
    }
    if (batchSize == 1) {
      for (var value : allocations) {
        jdbc.update(INSERT, ps -> bind(ps, settlementId, value));
      }
      return;
    }
    jdbc.batchUpdate(INSERT, allocations, batchSize, (ps, value) -> bind(ps, settlementId, value));
  }

  private static void bind(
      PreparedStatement ps, long settlementId, SettlementCalculation.Allocation value)
      throws SQLException {
    long scheduled = value.scheduled();
    SettlementWorker.requireSafeIntegers(value.unitSeconds(), scheduled);
    ps.setLong(1, settlementId);
    ps.setLong(2, value.account());
    ps.setLong(3, value.unitSeconds());
    ps.setBigDecimal(4, value.smp());
    ps.setBigDecimal(5, value.rec());
    ps.setBigDecimal(6, value.cost());
    ps.setBigDecimal(7, value.pnl());
    ps.setLong(8, scheduled);
    ps.setString(9, scheduled == 0 ? "SKIPPED" : "PENDING");
    ps.setString(10, value.rawPnl().numerator().toString());
    ps.setString(11, value.rawPnl().denominator().toString());
    ps.setString(12, value.payout().numerator().toString());
    ps.setString(13, value.payout().denominator().toString());
    ps.setBigDecimal(14, value.accountingAdjustment());
  }
}

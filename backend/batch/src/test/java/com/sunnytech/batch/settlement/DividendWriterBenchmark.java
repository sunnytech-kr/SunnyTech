package com.sunnytech.batch.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sunnytech.batch.settlement.SettlementCalculation.Allocation;
import com.sunnytech.batch.settlement.SettlementCalculation.Fraction;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.LongStream;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** Opt-in only. Uses the same InnoDB schema and foreign keys as the local batch job. */
public final class DividendWriterBenchmark {
  private static final int[] SIZES = {1, 100, 500, 1000};
  private static final List<Allocation> ROWS =
      LongStream.rangeClosed(1, 2000).mapToObj(DividendWriterBenchmark::allocation).toList();

  private static Allocation allocation(long account) {
    BigDecimal net = BigDecimal.valueOf(account % 701).add(new BigDecimal("0.75"));
    Fraction basis = Fraction.of(net, BigDecimal.ONE);
    return new Allocation(
        account,
        2419200,
        net.add(BigDecimal.TEN),
        BigDecimal.TEN,
        BigDecimal.valueOf(20),
        basis,
        basis);
  }

  public static void main(String[] args) throws SQLException {
    int port = Integer.parseInt(System.getenv().getOrDefault("PERF_DB_PORT", "13306"));
    String password = Objects.requireNonNull(System.getenv("PERF_DB_PASSWORD"));
    String base = "jdbc:mysql://127.0.0.1:" + port + "/sunnytech_perf?rewriteBatchedStatements=";
    System.out.println("rewrite,batch_size,trial,rows,total_krw,com_insert,elapsed_ms");
    // Alternate driver modes and rotate sizes to reduce systematic order effects.
    for (int trial = 0; trial <= 3; trial++) {
      for (int mode = 0; mode < 2; mode++) {
        boolean rewrite = (trial + mode) % 2 == 1;
        try (var connection = DriverManager.getConnection(base + rewrite, "perf", password)) {
          connection.setAutoCommit(false);
          JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
          for (int i = 0; i < SIZES.length; i++) {
            try {
              int size = SIZES[(trial + i) % SIZES.length];
              measure(jdbc, rewrite, size, trial);
            } finally {
              connection.rollback();
            }
          }
        }
      }
    }
    verifyRetry(base + true, password);
  }

  private static void verifyRetry(String url, String password) throws SQLException {
    try (var connection = DriverManager.getConnection(url, "perf", password)) {
      connection.setAutoCommit(false);
      JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      DividendWriter writer = new DividendWriter(jdbc, 500);
      var duplicate = new ArrayList<>(ROWS);
      duplicate.set(500, ROWS.get(0));
      String count = "SELECT COUNT(*) FROM dividend WHERE settlement_id=1";
      try {
        var failure = assertThrows(DataAccessException.class, () -> writer.write(1L, duplicate));
        assertEquals(
            1062,
            assertInstanceOf(SQLException.class, failure.getMostSpecificCause()).getErrorCode());
        assertEquals(500L, jdbc.queryForObject(count, Long.class));
      } finally {
        connection.rollback();
      }
      try {
        assertEquals(0L, jdbc.queryForObject(count, Long.class));
        writer.write(1L, ROWS);
        verifyRows(jdbc);
      } finally {
        connection.rollback();
      }
    }
  }

  private static void measure(JdbcTemplate jdbc, boolean rewrite, int size, int trial) {
    assertEquals(
        0L, jdbc.queryForObject("SELECT COUNT(*) FROM dividend WHERE settlement_id=1", Long.class));
    DividendWriter writer = new DividendWriter(jdbc, size);
    long before = inserts(jdbc);
    long start = System.nanoTime();
    writer.write(1L, ROWS);
    long elapsed = System.nanoTime() - start;
    long statements = inserts(jdbc) - before;
    assertTrue(statements > 0);
    long total = verifyRows(jdbc);
    System.out.printf(
        Locale.ROOT,
        "%b,%d,%d,%d,%d,%d,%.3f%n",
        rewrite,
        size,
        trial,
        ROWS.size(),
        total,
        statements,
        elapsed / 1_000_000.0);
  }

  private static long verifyRows(JdbcTemplate jdbc) {
    List<Allocation> actual =
        jdbc.query(
            "SELECT * FROM dividend WHERE settlement_id=1 ORDER BY account_id",
            (r, i) -> {
              Allocation a = ROWS.get(i);
              assertTrue(r.getLong("id") > 0);
              assertEquals(a.account(), r.getLong("account_id"));
              assertEquals(a.unitSeconds(), r.getLong("holding_unit_seconds"));
              assertEquals(a.scheduled(), r.getLong("scheduled_amount_krw"));
              assertEquals(a.scheduled() == 0 ? "SKIPPED" : "PENDING", r.getString("status"));
              assertEquals(0, a.smp().compareTo(r.getBigDecimal("allocated_smp_revenue_krw")));
              assertEquals(0, a.rec().compareTo(r.getBigDecimal("allocated_rec_revenue_krw")));
              assertEquals(0, a.cost().compareTo(r.getBigDecimal("allocated_operating_cost_krw")));
              assertEquals(0, a.pnl().compareTo(r.getBigDecimal("allocated_pnl_krw")));
              assertEquals(
                  0,
                  a.accountingAdjustment().compareTo(r.getBigDecimal("accounting_adjustment_krw")));
              assertEquals(a.rawPnl().numerator().toString(), r.getString("raw_pnl_numerator"));
              assertEquals(a.rawPnl().denominator().toString(), r.getString("raw_pnl_denominator"));
              assertEquals(a.payout().numerator().toString(), r.getString("payout_numerator"));
              assertEquals(a.payout().denominator().toString(), r.getString("payout_denominator"));
              return a;
            });
    assertEquals(ROWS.size(), actual.size());
    Long total =
        jdbc.queryForObject(
            "SELECT SUM(scheduled_amount_krw) FROM dividend WHERE settlement_id=1", Long.class);
    assertEquals(ROWS.stream().mapToLong(Allocation::scheduled).sum(), total);
    return total;
  }

  private static long inserts(JdbcTemplate jdbc) {
    return jdbc.queryForObject("SHOW SESSION STATUS LIKE 'Com_insert'", (r, i) -> r.getLong(2));
  }
}

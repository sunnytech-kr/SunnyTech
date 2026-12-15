package com.sunnytech.api.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.trade.dto.TradeRequest;
import com.sunnytech.api.trade.dto.TradeRequest.Side;
import com.sunnytech.api.trade.service.TradeService;
import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:trade-cutoff;MODE=MySQL;LOCK_TIMEOUT=10000",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/trade-h2.sql,classpath:db/migration/V4__separate_admin_trading_status.sql,classpath:db/migration/V5__unique_unit_entry_event_account.sql"
    })
@ActiveProfiles("test")
class TradeSettlementCutoffIntegrationTest {
  // 2030-02-01 00:00 KST, represented in UTC as specified by the DB contract.
  private static final LocalDateTime CUTOFF = LocalDateTime.of(2030, 1, 31, 15, 0);
  private static final TradeRequest BUY = new TradeRequest(1, Side.BUY, 1, "v1");

  @Autowired private TradeService trades;
  @Autowired private JdbcTemplate db;
  @Autowired private PlatformTransactionManager transactions;

  @Test
  void waitingTradeReadsCommittedCutoffAndCanRetryAtTheBoundary() throws Exception {
    seedPlant();
    db.execute("CREATE TABLE test_clock (now_utc DATETIME(6) NOT NULL)");
    db.update("INSERT INTO test_clock VALUES (?)", CUTOFF.minusSeconds(1));
    db.execute("DROP ALIAS UTC_TIMESTAMP");
    db.execute(
        """
        CREATE ALIAS UTC_TIMESTAMP AS '
        java.time.LocalDateTime utcTimestamp(java.sql.Connection connection, int precision)
            throws java.sql.SQLException {
          try (var statement = connection.createStatement();
               var result = statement.executeQuery("SELECT now_utc FROM test_clock")) {
            result.next();
            return result.getObject(1, java.time.LocalDateTime.class);
          }
        }'
        """);
    assertThat(trades.execute(1, "before-close", BUY).trade().tradeSeq()).isEqualTo(1);

    var worker = Executors.newSingleThreadExecutor();
    try {
      var waitingTrade =
          new TransactionTemplate(transactions)
              .execute(
                  status -> {
                    // Simulate the future settlement writer's documented lock and cutoff.
                    db.queryForObject("SELECT id FROM plant WHERE id = 1 FOR UPDATE", Long.class);
                    var started = new CountDownLatch(1);
                    var pending =
                        worker.submit(
                            () -> {
                              started.countDown();
                              return trades.execute(1, "at-close", BUY);
                            });
                    await(started);
                    assertThatThrownBy(() -> pending.get(250, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);
                    assertState(1, 9_000);
                    db.update(
                        """
                        INSERT INTO settlement (plant_id, settlement_month, period_start_at,
                            period_end_at, settlement_duration_seconds, cutoff_trade_seq, status)
                        SELECT 1, DATE '2030-01-01', ?, ?, 2678400, COALESCE(MAX(trade_seq), 0), 'READY'
                        FROM trade WHERE plant_id = 1 AND executed_at < ?
                        """,
                        CUTOFF.minusDays(31),
                        CUTOFF,
                        CUTOFF);
                    return pending;
                  });

      assertThatThrownBy(() -> waitingTrade.get(10, TimeUnit.SECONDS))
          .isInstanceOf(ExecutionException.class)
          .hasCauseInstanceOf(BusinessException.class)
          .satisfies(
              failure ->
                  assertThat(((BusinessException) failure.getCause()).errorCode())
                      .isEqualTo(ErrorCode.TRADE_TEMPORARILY_UNAVAILABLE));
      assertState(1, 9_000);

      db.update("UPDATE test_clock SET now_utc = ?", CUTOFF);
      var accepted = trades.execute(1, "at-close", BUY);
      assertThat(accepted.replayed()).isFalse();
      assertThat(accepted.trade().tradeSeq()).isEqualTo(2);
      assertThat(accepted.trade().executedAt().toLocalDateTime()).isEqualTo(CUTOFF.plusHours(9));
      assertThat(scalar("SELECT cutoff_trade_seq FROM settlement WHERE plant_id = 1")).isEqualTo(1);
      assertState(2, 8_000);
    } finally {
      worker.shutdownNow();
    }
  }

  private void seedPlant() {
    db.update(
        "INSERT INTO member (id, email, role, status) VALUES (1, 'cutoff@example.test', 'USER', 'ACTIVE')");
    db.update(
        """
        INSERT INTO plant (id, source_code, external_id, name, operation_status, issued_at,
                           operation_start_date, operation_end_date, total_issued_units)
        VALUES (1, 'test', 'cutoff', 'Test plant', 'ACTIVE', TIMESTAMP '2029-01-01 00:00:00',
                DATE '2029-01-01', DATE '2031-01-01', 10)
        """);
    db.update(
        "INSERT INTO valuation (id, plant_id, valuation_status, analysis_status) VALUES (1, 1, 'SUCCESS', 'PENDING')");
    db.update(
        """
        INSERT INTO plant_price (plant_id, version, valuation_id, unit_price_krw,
                                 trading_status, change_reason, effective_at)
        VALUES (1, 'v1', 1, 1000, 'ACTIVE', 'TEST', TIMESTAMP '2029-01-01 00:00:00')
        """);
    db.update("UPDATE plant SET current_version = 'v1' WHERE id = 1");
    db.update(
        "INSERT INTO account (id, member_id, kind, initial_cash_krw, balance_krw) VALUES (11, 1, 'USER', 10000, 10000)");
    db.update(
        "INSERT INTO account (id, plant_id, kind, initial_cash_krw, balance_krw) VALUES (21, 1, 'TRADING', 1000, 1000)");
    db.update(
        "INSERT INTO holding (account_id, plant_id, quantity, acquisition_cost_krw) VALUES (21, 1, 10, 0)");
  }

  private void assertState(long tradesCount, long userBalance) {
    assertThat(scalar("SELECT COUNT(*) FROM trade")).isEqualTo(tradesCount);
    assertThat(scalar("SELECT last_trade_seq FROM plant WHERE id = 1")).isEqualTo(tradesCount);
    assertThat(scalar("SELECT balance_krw FROM account WHERE id = 11")).isEqualTo(userBalance);
    assertThat(scalar("SELECT balance_krw FROM account WHERE id = 21"))
        .isEqualTo(1_000 + tradesCount * 1_000);
    assertThat(scalar("SELECT quantity FROM holding WHERE account_id = 11")).isEqualTo(tradesCount);
    assertThat(scalar("SELECT quantity FROM holding WHERE account_id = 21"))
        .isEqualTo(10 - tradesCount);
    assertThat(scalar("SELECT COUNT(*) FROM ledger_event")).isEqualTo(tradesCount);
    assertThat(scalar("SELECT COUNT(*) FROM cash_entry")).isEqualTo(tradesCount * 2);
    assertThat(scalar("SELECT COUNT(*) FROM unit_entry")).isEqualTo(tradesCount * 2);
  }

  private long scalar(String sql) {
    return db.queryForObject(sql, Long.class);
  }

  private static void await(CountDownLatch started) {
    try {
      assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
    } catch (InterruptedException interruption) {
      Thread.currentThread().interrupt();
      throw new AssertionError(interruption);
    }
  }
}

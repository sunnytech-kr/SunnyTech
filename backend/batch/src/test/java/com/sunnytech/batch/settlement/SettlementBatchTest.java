package com.sunnytech.batch.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sunnytech.api.dividend.repository.DividendDetailMapper;
import com.sunnytech.api.dividend.service.DividendDetailService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.springframework.batch.core.launch.support.TaskExecutorJobLauncher;
import org.springframework.batch.core.repository.support.JobRepositoryFactoryBean;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class SettlementBatchTest {
  private int parallelism = 1;

  private record Fixture(JdbcTemplate jdbc, SettlementWorker worker, ApplicationRunner runner) {}

  private Fixture fixture() throws Exception {
    return fixture(SettlementWorker.DEFAULT_BATCH_SIZE);
  }

  private Fixture fixture(int batchSize) throws Exception {
    return fixture(batchSize, 1);
  }

  private Fixture fixture(int batchSize, int chunkSize) throws Exception {
    return fixture(batchSize, chunkSize, "single");
  }

  private Fixture fixture(int batchSize, int chunkSize, String mode) throws Exception {
    var db =
        new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    new ResourceDatabasePopulator(
            new ClassPathResource("db/settlement-run.sql"),
            new ClassPathResource("db/migration/V7__dividend_payout_basis.sql"),
            new ClassPathResource("org/springframework/batch/core/schema-h2.sql"))
        .execute(db);
    var jdbc = new JdbcTemplate(db);
    var manager = new DataSourceTransactionManager(db);
    var factory = new JobRepositoryFactoryBean();
    factory.setDataSource(db);
    factory.setTransactionManager(manager);
    factory.afterPropertiesSet();
    var jobs = factory.getObject();

    var launcher = new TaskExecutorJobLauncher();
    launcher.setJobRepository(jobs);
    launcher.afterPropertiesSet();
    var worker = new SettlementWorker(jdbc, manager, batchSize, chunkSize, mode);
    var configuration = new SettlementJobConfiguration();
    var job = configuration.monthlySettlementJob(jobs, manager, worker);
    var runner = configuration.settlementQueueRunner(launcher, job, worker, db, parallelism, false);
    return new Fixture(jdbc, worker, runner);
  }

  @Test
  void parallelDispatchOverlapsPlantsButPreservesQueueOrderWithinPlant() {
    var first = new SettlementWorker.Run(1, 1, 10, java.time.LocalDate.of(2026, 10, 1));
    var second = new SettlementWorker.Run(2, 2, 10, java.time.LocalDate.of(2026, 11, 1));
    var other = new SettlementWorker.Run(3, 3, 20, java.time.LocalDate.of(2026, 10, 1));
    var ready = new java.util.concurrent.CountDownLatch(2);
    var events = new java.util.concurrent.CopyOnWriteArrayList<Long>();
    SettlementJobConfiguration.dispatch(
        List.of(first, second, other),
        2,
        run -> {
          if (run != second) {
            ready.countDown();
            try {
              assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS));
            } catch (InterruptedException exception) {
              Thread.currentThread().interrupt();
              throw new AssertionError(exception);
            }
          }
          events.add(run.id());
        });
    assertEquals(3, events.size());
    assertTrue(events.indexOf(1L) < events.indexOf(2L));
  }

  @Test
  void parallelFailurePreservesOtherPlantAndSharedRecipientOnRetry() throws Exception {
    parallelism = 2;
    var fixture = fixture(100, 1);
    var jdbc = fixture.jdbc;
    jdbc.update(
        "INSERT INTO plant SELECT 2, market_region,rec_weight,monthly_cost_krw,3,issued_at FROM plant WHERE id=1");
    jdbc.update(
        "INSERT INTO settlement(id,plant_id,settlement_month,period_start_at,period_end_at,cutoff_trade_seq,status) SELECT 2,2,settlement_month,period_start_at,period_end_at,1,status FROM settlement WHERE id=1");
    jdbc.update(
        "INSERT INTO operation_log(id,settlement_id,operation_type,status,active_range_key) VALUES(2,2,'SETTLEMENT_RUN','QUEUED','SETTLEMENT:2')");
    jdbc.update(
        "INSERT INTO account(id,plant_id,kind,balance_krw) VALUES (5,2,'TRADING',0),(6,2,'BUSINESS',0)");
    jdbc.update("INSERT INTO trade VALUES(3,2,1,'2026-11-30 14:00:00',3,'BUY',1)");
    jdbc.update(
        "INSERT INTO ledger_event(id,kind,issued_plant_id,trade_id) VALUES(13,'ISSUE',2,NULL),(14,'BUY',NULL,3)");
    jdbc.update("INSERT INTO unit_entry VALUES(6,13,2,5,3),(7,14,2,5,-1),(8,14,2,3,1)");
    jdbc.update(
        "INSERT INTO generation_hourly SELECT 2,hour_at,generation_kwh,import_log_id,data_status FROM generation_hourly WHERE plant_id=1");
    jdbc.update("ALTER TABLE cash_entry ADD CONSTRAINT block_second CHECK(account_id<>4)");
    var args = new DefaultApplicationArguments();
    fixture.runner.run(args);
    assertEquals("PARTIAL_FAILED", status(jdbc, 1));
    assertEquals("COMPLETED", status(jdbc, 2));
    assertEquals(200L, balance(jdbc, 3));
    jdbc.update("ALTER TABLE cash_entry DROP CONSTRAINT block_second");
    jdbc.update(
        "INSERT INTO operation_log(id,settlement_id,operation_type,status,active_range_key) VALUES(3,1,'SETTLEMENT_RUN','QUEUED','SETTLEMENT:1')");
    fixture.runner.run(args);
    assertEquals("COMPLETED", status(jdbc, 3));
    assertEquals(200L, balance(jdbc, 3));
    assertEquals(100L, balance(jdbc, 4));
    assertEquals(3L, count(jdbc, "SELECT COUNT(*) FROM ledger_event WHERE kind='DIVIDEND'"));
    assertEquals(300L, count(jdbc, "SELECT SUM(paid_total_krw) FROM settlement"));
  }

  @Test
  void rejectsUnsupportedPaymentChunkSize() {
    assertThrows(IllegalArgumentException.class, () -> fixture(1, 0));
    assertThrows(IllegalArgumentException.class, () -> fixture(1, 11));
  }

  private Fixture twentyOneRecipients(int chunkSize, String mode) throws Exception {
    var fixture = fixture(SettlementWorker.DEFAULT_BATCH_SIZE, chunkSize, mode);
    var jdbc = fixture.jdbc;
    // Two existing one-unit buyers, 19 more buying 3 through 21 units, one platform unit.
    jdbc.update("UPDATE plant SET total_issued_units=231");
    jdbc.update("UPDATE unit_entry SET delta_units=231 WHERE event_id=10");
    jdbc.update("UPDATE settlement SET cutoff_trade_seq=21");
    jdbc.update("UPDATE smp_hourly SET price_krw_per_kwh=23100");
    for (int seq = 3; seq <= 21; seq++) {
      int user = seq + 2;
      int event = seq + 10;
      jdbc.update("INSERT INTO account(id,kind,balance_krw) VALUES(?,'USER',0)", user);
      jdbc.update(
          "INSERT INTO trade VALUES(?,1,?,'2026-11-30 14:00:00',?,'BUY',?)", seq, seq, user, seq);
      jdbc.update("INSERT INTO ledger_event(id,kind,trade_id) VALUES(?,'BUY',?)", event, seq);
      jdbc.update(
          "INSERT INTO unit_entry VALUES(?,?,1,1,?),(?,?,1,?,?)",
          seq * 2,
          event,
          -seq,
          seq * 2 + 1,
          event,
          user,
          seq);
    }
    return fixture;
  }

  @ParameterizedTest
  @ValueSource(strings = {"single", "accounts", "cash", "bulk"})
  void failedChunkRollsBackAndRestartMatchesSingleAndChunkedPayments(String mode) throws Exception {
    var args = new DefaultApplicationArguments();
    var single = twentyOneRecipients(1, "single");
    single.runner.run(args);
    assertEquals("COMPLETED", status(single.jdbc, 1));
    var chunked = twentyOneRecipients(10, mode);
    chunked.runner.run(args);
    assertEquivalentPayments(single.jdbc, chunked.jdbc, 1);

    var interrupted = twentyOneRecipients(10, mode);
    var jdbc = interrupted.jdbc;
    jdbc.update("ALTER TABLE cash_entry ADD CONSTRAINT fail_fifteenth CHECK (account_id<>17)");
    interrupted.runner.run(args);
    assertEquals("PARTIAL_FAILED", status(jdbc, 1));
    // A multi-row statement cannot reliably identify which recipient caused a failure.
    boolean individual = mode.equals("single") || mode.equals("accounts");
    for (int user = 3; user <= 23; user++) {
      String expected = user <= 12 ? "PAID" : individual && user == 17 ? "FAILED" : "PENDING";
      assertEquals(
          expected,
          jdbc.queryForObject(
              "SELECT status FROM dividend WHERE account_id=?", String.class, user));
      assertEquals(user <= 12 ? balance(single.jdbc, user) : 0L, balance(jdbc, user));
    }
    assertEquals(
        individual ? List.of(17L) : List.of(),
        jdbc.queryForList(
            "SELECT account_id FROM dividend WHERE failure_code='DIVIDEND_PAYMENT_FAILED'",
            Long.class));
    assertEquals(17700L, balance(jdbc, 2));
    assertEquals(5400L, count(jdbc, "SELECT SUM(paid_amount_krw) FROM dividend"));
    assertEquals(5400L, paidTotal(jdbc));
    assertEquals(10L, count(jdbc, "SELECT COUNT(*) FROM ledger_event WHERE kind='DIVIDEND'"));
    assertEquals(21L, count(jdbc, "SELECT COUNT(*) FROM cash_entry"));

    jdbc.update("ALTER TABLE cash_entry DROP CONSTRAINT fail_fifteenth");
    jdbc.update(
        "INSERT INTO operation_log(id,settlement_id,operation_type,status,active_range_key) "
            + "VALUES(2,1,'SETTLEMENT_RUN','QUEUED','SETTLEMENT:1')");
    interrupted.runner.run(args);
    assertEquals(1L, count(jdbc, "SELECT COUNT(*) FROM BATCH_JOB_INSTANCE"));
    assertEquals(2L, count(jdbc, "SELECT COUNT(*) FROM BATCH_JOB_EXECUTION"));
    assertEquivalentPayments(single.jdbc, jdbc, 2);
    interrupted.worker.pay(1);
    assertEquivalentPayments(single.jdbc, jdbc, 2);
  }

  private static void assertEquivalentPayments(JdbcTemplate single, JdbcTemplate actual, long run) {
    assertEquals("COMPLETED", status(actual, run));
    assertEquals(23000L, count(actual, "SELECT SUM(paid_amount_krw) FROM dividend"));
    assertEquals(23000L, paidTotal(actual));
    assertEquals(23000L, paidTotal(single));
    assertEquals(
        21L,
        count(
            actual, "SELECT COUNT(*) FROM dividend WHERE status='PAID' AND failure_code IS NULL"));
    assertEquals(21L, count(actual, "SELECT COUNT(*) FROM ledger_event WHERE kind='DIVIDEND'"));
    assertEquals(43L, count(actual, "SELECT COUNT(*) FROM cash_entry"));
    for (String sql :
        List.of(
            "SELECT account_id,scheduled_amount_krw,paid_amount_krw FROM dividend ORDER BY account_id",
            "SELECT id,balance_krw FROM account ORDER BY id",
            """
        SELECT e.kind,d.account_id AS recipient,c.account_id,c.delta_krw,c.balance_after_krw
        FROM cash_entry c JOIN ledger_event e ON c.event_id=e.id
        LEFT JOIN dividend d ON d.id=e.dividend_id
        ORDER BY c.id
        """)) {
      assertEquals(single.queryForList(sql), actual.queryForList(sql));
    }
  }

  @Test
  void failedSecondSnapshotRowRollsBackAndRetryMatchesSingleInserts() throws Exception {
    var single = fixture(1);
    var args = new DefaultApplicationArguments();
    single.runner.run(args);
    assertEquals("COMPLETED", status(single.jdbc, 1));
    var batched = fixture();
    var jdbc = batched.jdbc;
    jdbc.update("ALTER TABLE dividend ADD CONSTRAINT fail_second CHECK (account_id<>4)");
    batched.runner.run(args);
    assertEquals("FAILED", status(jdbc, 1));
    assertEquals(0L, count(jdbc, "SELECT COUNT(*) FROM dividend"));
    assertEquals(0L, count(jdbc, "SELECT COUNT(*) FROM cash_entry"));
    assertEquals(
        0L, count(jdbc, "SELECT COUNT(*) FROM settlement WHERE snapshot_fixed_at IS NOT NULL"));

    jdbc.update("ALTER TABLE dividend DROP CONSTRAINT fail_second");
    // The retry API requeues the same settlement because its snapshot was not fixed.
    jdbc.update("UPDATE settlement SET status='PROCESSING'");
    jdbc.update(
        "INSERT INTO operation_log(id,settlement_id,operation_type,status,active_range_key) "
            + "VALUES(2,1,'SETTLEMENT_RUN','QUEUED','SETTLEMENT:1')");
    batched.runner.run(args);
    assertEquals("COMPLETED", status(jdbc, 2));
    assertEquals(1L, count(jdbc, "SELECT COUNT(*) FROM BATCH_JOB_INSTANCE"));
    assertEquals(2L, count(jdbc, "SELECT COUNT(*) FROM BATCH_JOB_EXECUTION"));
    String rows =
        """
        SELECT account_id,holding_unit_seconds,allocated_smp_revenue_krw,allocated_rec_revenue_krw,
          allocated_operating_cost_krw,allocated_pnl_krw,scheduled_amount_krw,paid_amount_krw,status,
          raw_pnl_numerator,raw_pnl_denominator,payout_numerator,payout_denominator,accounting_adjustment_krw
        FROM dividend ORDER BY account_id
        """;
    assertEquals(single.jdbc.queryForList(rows), jdbc.queryForList(rows));
    assertEquals(200L, count(jdbc, "SELECT SUM(paid_amount_krw) FROM dividend"));
    assertEquals(2L, count(jdbc, "SELECT COUNT(*) FROM ledger_event WHERE kind='DIVIDEND'"));
    for (long account : List.of(2L, 3L, 4L)) {
      assertEquals(balance(single.jdbc, account), balance(jdbc, account));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"single", "accounts", "cash", "bulk"})
  void orderedEntriesWhenBusinessAccountIdFallsBetweenRecipients(String mode) throws Exception {
    var fixture = fixture(SettlementWorker.DEFAULT_BATCH_SIZE, 10, mode);
    var jdbc = fixture.jdbc;
    // Trade order is 5 then 3. Pay in ascending recipient order with business account 4.
    jdbc.update("UPDATE account SET id=5 WHERE id=4");
    jdbc.update("UPDATE account SET id=4 WHERE id=2");
    jdbc.update("UPDATE trade SET account_id=CASE id WHEN 1 THEN 5 ELSE 3 END");
    jdbc.update(
        "UPDATE unit_entry SET account_id=CASE event_id WHEN 11 THEN 5 ELSE 3 END WHERE account_id IN (3,4)");
    jdbc.update("UPDATE account SET balance_krw=id*10");
    fixture.runner.run(new DefaultApplicationArguments());
    assertEquals("COMPLETED", status(jdbc, 1));
    assertEquals(
        List.of(4L, 4L, 3L, 4L, 5L),
        jdbc.queryForList("SELECT account_id FROM cash_entry ORDER BY id", Long.class));
    assertEquals(
        List.of(340L, 240L, 130L, 140L, 150L),
        jdbc.queryForList("SELECT balance_after_krw FROM cash_entry ORDER BY id", Long.class));
    assertEquals(
        List.of(130L, 140L, 150L),
        jdbc.queryForList("SELECT balance_krw FROM account WHERE id>=3 ORDER BY id", Long.class));
  }

  @ParameterizedTest
  @ValueSource(strings = {"single", "accounts", "cash", "bulk"})
  void zeroGenerationLeavesNoPayoutOrPaidTotal(String mode) throws Exception {
    var fixture = fixture(SettlementWorker.DEFAULT_BATCH_SIZE, 10, mode);
    var jdbc = fixture.jdbc;
    jdbc.update("UPDATE generation_hourly SET generation_kwh=0");
    fixture.runner.run(new DefaultApplicationArguments());
    assertEquals("NO_DIVIDEND", jdbc.queryForObject("SELECT status FROM settlement", String.class));
    assertEquals(0L, paidTotal(jdbc));
    assertEquals(0L, count(jdbc, "SELECT COUNT(*) FROM cash_entry"));
  }

  private static long paidTotal(JdbcTemplate jdbc) {
    return count(jdbc, "SELECT paid_total_krw FROM settlement WHERE id=1");
  }

  @Test
  void duplicatePaymentReconcilesTotalWithoutNewEntries() throws Exception {
    var fixture = fixture();
    var jdbc = fixture.jdbc;
    fixture.runner.run(new DefaultApplicationArguments());
    fixture.worker.pay(1);
    assertEquals(200L, paidTotal(jdbc));
    assertEquals(5L, count(jdbc, "SELECT COUNT(*) FROM cash_entry"));
    jdbc.update("UPDATE settlement SET paid_total_krw=199");
    assertThrows(SettlementReconciliationException.class, () -> fixture.worker.pay(1));
    assertEquals(5L, count(jdbc, "SELECT COUNT(*) FROM cash_entry"));
  }

  @Test
  void limitsPayoutToPeriodIncomeEvenWithExtraBusinessCash() throws Exception {
    var fixture = fixture();
    var jdbc = fixture.jdbc;
    jdbc.update("ALTER TABLE cash_entry ADD CONSTRAINT block_second CHECK (account_id<>4)");
    fixture.runner.run(new DefaultApplicationArguments());
    jdbc.update("ALTER TABLE cash_entry DROP CONSTRAINT block_second");
    assertEquals(100L, paidTotal(jdbc));
    // Keep the plan sum balanced but force the second payment one won above monthly funding.
    jdbc.update("UPDATE settlement SET platform_amount_krw=-1");
    jdbc.update("UPDATE dividend SET scheduled_amount_krw=201 WHERE account_id=4");
    jdbc.update("UPDATE account SET balance_krw=500 WHERE id=2");
    var failure = assertThrows(IllegalStateException.class, () -> fixture.worker.pay(1));
    assertEquals("Payment exceeds this month's funds", failure.getMessage());
    assertEquals(100L, paidTotal(jdbc));
    assertEquals(500L, balance(jdbc, 2));
    assertEquals(0L, balance(jdbc, 4));
    assertEquals(3L, count(jdbc, "SELECT COUNT(*) FROM cash_entry"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"single", "accounts", "cash", "bulk"})
  void paidTotalWriteFailureRollsBackBothRecipients(String mode) throws Exception {
    var fixture = fixture(SettlementWorker.DEFAULT_BATCH_SIZE, 10, mode);
    var jdbc = fixture.jdbc;
    jdbc.update("ALTER TABLE settlement ADD CONSTRAINT block_total CHECK (paid_total_krw=0)");
    fixture.runner.run(new DefaultApplicationArguments());
    assertEquals("FAILED", status(jdbc, 1));
    assertEquals(0L, paidTotal(jdbc));
    assertEquals(300L, balance(jdbc, 2));
    assertEquals(0L, balance(jdbc, 3));
    assertEquals(0L, balance(jdbc, 4));
    assertEquals(1L, count(jdbc, "SELECT COUNT(*) FROM cash_entry"));
    assertEquals(0L, count(jdbc, "SELECT COUNT(*) FROM ledger_event WHERE kind='DIVIDEND'"));
    assertEquals(2L, count(jdbc, "SELECT COUNT(*) FROM dividend WHERE status='PENDING'"));
    jdbc.update("ALTER TABLE settlement DROP CONSTRAINT block_total");
    fixture.worker.pay(1);
    assertEquals(200L, paidTotal(jdbc));
    assertEquals(5L, count(jdbc, "SELECT COUNT(*) FROM cash_entry"));
  }

  @Test
  void approvedJobInstanceRestartsAndOnlyPaysUnpaidRecipient() throws Exception {
    var fixture = fixture();
    var jdbc = fixture.jdbc;
    var worker = fixture.worker;
    var runner = fixture.runner;
    var args = new DefaultApplicationArguments();

    jdbc.update(
        "ALTER TABLE cash_entry ADD CONSTRAINT inject_failure CHECK (account_id<>4 OR delta_krw<=0)");
    // Simulate an interrupted scheduler between claiming the row and creating a Batch execution.
    worker.claim(worker.queued().get(0));
    assertFalse(worker.requeueUnlaunchedRun(1));
    runner.run(args);
    assertEquals("PROCESSING", status(jdbc, 1));
    assertEquals(0L, count(jdbc, "SELECT COUNT(*) FROM BATCH_JOB_EXECUTION"));
    jdbc.update(
        "UPDATE operation_log SET started_at=TIMESTAMPADD(MINUTE,-6,UTC_TIMESTAMP(6)) WHERE id=1");
    runner.run(new DefaultApplicationArguments("--settlement.run.recover-id=1"));
    assertEquals("PARTIAL_FAILED", status(jdbc, 1));
    assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM settlement", String.class));
    assertEquals(100L, balance(jdbc, 3));
    assertEquals(0L, balance(jdbc, 4));
    assertEquals(200L, balance(jdbc, 2));
    assertEquals(1L, count(jdbc, "SELECT COUNT(*) FROM dividend WHERE status='PAID'"));
    assertEquals(1L, count(jdbc, "SELECT COUNT(*) FROM dividend WHERE status='FAILED'"));

    // Even an unlinked row cannot be requeued if Spring Batch already created its execution.
    long firstExecution = count(jdbc, "SELECT job_execution_id FROM operation_log WHERE id=1");
    jdbc.update(
        "UPDATE operation_log SET status='PROCESSING',active_range_key='SETTLEMENT:1',"
            + "job_execution_id=NULL,started_at=TIMESTAMPADD(MINUTE,-6,UTC_TIMESTAMP(6)) WHERE id=1");
    assertFalse(worker.requeueUnlaunchedRun(1));
    // Simulate the JVM disappearing during the payout step after committing the first recipient.
    jdbc.update(
        "UPDATE operation_log SET job_execution_id=?,completed_at=NULL WHERE id=1", firstExecution);
    jdbc.update("UPDATE settlement SET status='PROCESSING'");
    jdbc.update("UPDATE dividend SET status='PENDING',failure_code=NULL WHERE account_id=4");
    jdbc.update(
        "UPDATE BATCH_JOB_EXECUTION SET STATUS='STARTED',END_TIME=NULL WHERE JOB_EXECUTION_ID=?",
        firstExecution);
    jdbc.update(
        "UPDATE BATCH_STEP_EXECUTION SET STATUS='STARTED',END_TIME=NULL WHERE JOB_EXECUTION_ID=? AND STEP_NAME='payMonthlySettlement'",
        firstExecution);
    assertThrows(
        IllegalArgumentException.class,
        () ->
            runner.run(
                new DefaultApplicationArguments("--settlement.run.recover-interrupted-id=1")));
    assertEquals("PROCESSING", status(jdbc, 1));
    runner.run(
        new DefaultApplicationArguments(
            "--settlement.run.recover-interrupted-id=1", "--settlement.run.worker-stopped=true"));
    assertFalse(worker.recoverInterruptedRun(1));
    assertEquals("PARTIAL_FAILED", status(jdbc, 1));
    assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM settlement", String.class));
    assertEquals(
        0L, count(jdbc, "SELECT COUNT(*) FROM operation_log WHERE active_range_key IS NOT NULL"));
    assertEquals(1L, count(jdbc, "SELECT COUNT(*) FROM BATCH_JOB_EXECUTION WHERE STATUS='FAILED'"));
    assertEquals(
        1L,
        count(
            jdbc,
            "SELECT COUNT(*) FROM BATCH_STEP_EXECUTION WHERE STEP_NAME='payMonthlySettlement' AND STATUS='FAILED'"));

    jdbc.update("ALTER TABLE cash_entry DROP CONSTRAINT inject_failure");
    // A newer observation must not replace the snapshot or amount on retry.
    jdbc.update("UPDATE generation_hourly SET generation_kwh=999");
    jdbc.update(
        "INSERT INTO operation_log(id,settlement_id,operation_type,status,active_range_key) "
            + "VALUES(2,1,'SETTLEMENT_RUN','QUEUED','SETTLEMENT:1')");
    runner.run(args);
    runner.run(args);

    assertEquals("COMPLETED", status(jdbc, 2));
    assertEquals("COMPLETED", jdbc.queryForObject("SELECT status FROM settlement", String.class));
    assertEquals(100L, balance(jdbc, 3));
    assertEquals(100L, balance(jdbc, 4));
    assertEquals(100L, balance(jdbc, 2));
    assertEquals(300L, count(jdbc, "SELECT distributable_income_krw FROM settlement"));
    assertEquals(1L, count(jdbc, "SELECT COUNT(*) FROM BATCH_JOB_INSTANCE"));
    assertEquals(2L, count(jdbc, "SELECT COUNT(*) FROM BATCH_JOB_EXECUTION"));
    assertNotEquals(
        count(jdbc, "SELECT job_execution_id FROM operation_log WHERE id=1"),
        count(jdbc, "SELECT job_execution_id FROM operation_log WHERE id=2"));
    assertEquals(
        1L, count(jdbc, "SELECT COUNT(*) FROM ledger_event WHERE kind='GENERATION_REVENUE'"));
    assertEquals(2L, count(jdbc, "SELECT COUNT(*) FROM ledger_event WHERE kind='DIVIDEND'"));
    assertEquals(5L, count(jdbc, "SELECT COUNT(*) FROM cash_entry"));

    // The financial transaction can finish before the scheduler closes its operation.
    long lastExecution = count(jdbc, "SELECT job_execution_id FROM operation_log WHERE id=2");
    jdbc.update(
        "UPDATE operation_log SET status='PROCESSING',active_range_key='SETTLEMENT:1',completed_at=NULL WHERE id=2");
    jdbc.update(
        "UPDATE BATCH_JOB_EXECUTION SET STATUS='STARTED',END_TIME=NULL WHERE JOB_EXECUTION_ID=?",
        lastExecution);
    runner.run(
        new DefaultApplicationArguments(
            "--settlement.run.recover-interrupted-id=2", "--settlement.run.worker-stopped=true"));
    assertEquals("COMPLETED", status(jdbc, 2));
    assertEquals(2L, count(jdbc, "SELECT COUNT(*) FROM BATCH_JOB_EXECUTION"));
    assertEquals(
        1L, count(jdbc, "SELECT COUNT(*) FROM BATCH_JOB_EXECUTION WHERE STATUS='COMPLETED'"));
    assertEquals(5L, count(jdbc, "SELECT COUNT(*) FROM cash_entry"));
  }

  @Test
  void migratingAnExistingPaidDividendPreservesPaymentWithoutInventingItsBasis() {
    var db =
        new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    var jdbc = new JdbcTemplate(db);
    jdbc.execute("CREATE TABLE dividend(id BIGINT PRIMARY KEY, paid_amount_krw BIGINT)");
    jdbc.update("INSERT INTO dividend VALUES(1,42)");
    new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V7__dividend_payout_basis.sql"))
        .execute(db);
    assertEquals(
        42L,
        count(
            jdbc,
            """
        SELECT paid_amount_krw FROM dividend WHERE id=1 AND raw_pnl_numerator IS NULL
        AND raw_pnl_denominator IS NULL AND payout_numerator IS NULL
        AND payout_denominator IS NULL AND accounting_adjustment_krw IS NULL
        """));
    assertThrows(
        DataIntegrityViolationException.class,
        () -> jdbc.update("UPDATE dividend SET payout_numerator='42' WHERE id=1"));
  }

  @Test
  void readsExactBasisFromFixedSnapshotWhenUserGetsTheAccountingRemainder() throws Exception {
    var fixture = fixture();
    var jdbc = fixture.jdbc;
    jdbc.update("ALTER TABLE account ADD COLUMN member_id BIGINT");
    jdbc.update("UPDATE account SET member_id=77 WHERE id=3");
    jdbc.update("UPDATE plant SET issued_at='2026-11-30 13:00:00',total_issued_units=1");
    jdbc.update("UPDATE unit_entry SET delta_units=1 WHERE event_id=10");
    jdbc.update("UPDATE trade SET executed_at='2026-11-30 13:00:00' WHERE id=1");
    jdbc.update("UPDATE trade SET account_id=3, side='REDEEM' WHERE id=2");
    jdbc.update("UPDATE ledger_event SET kind='REDEEM' WHERE id=12");
    jdbc.update("UPDATE unit_entry SET delta_units=1 WHERE id=4");
    jdbc.update("UPDATE unit_entry SET account_id=3,delta_units=-1 WHERE id=5");
    jdbc.update("UPDATE smp_hourly SET price_krw_per_kwh=0.52");
    jdbc.update("INSERT INTO generation_hourly VALUES(1,'2026-11-30 22:00:00',1,100,'COMPLETE')");
    jdbc.update("INSERT INTO smp_hourly VALUES('SEOUL','2026-11-30 22:00:00',0.99,101,'COMPLETE')");
    fixture.runner.run(new DefaultApplicationArguments());

    // Corrections to observations after fixing the snapshot cannot change the payout explanation.
    jdbc.update("UPDATE smp_hourly SET price_krw_per_kwh=900");
    var factory = new SqlSessionFactoryBean();
    factory.setDataSource(jdbc.getDataSource());
    factory.setMapperLocations(new ClassPathResource("mapper/DividendDetailMapper.xml"));
    try (var session = factory.getObject().openSession()) {
      var reader = new DividendDetailService(session.getMapper(DividendDetailMapper.class));
      var result = reader.read(77, count(jdbc, "SELECT id FROM dividend WHERE account_id=3"));
      assertEquals("99", result.rawPnlNumerator());
      assertEquals("100", result.rawPnlDenominator());
      assertEquals("99", result.payoutNumerator());
      assertEquals("100", result.payoutDenominator());
      assertEquals(0, new BigDecimal("0.49").compareTo(result.accountingAdjustmentKrw()));
      assertEquals(0, new BigDecimal("1.48").compareTo(result.allocatedPnlKrw()));
      assertEquals(0L, result.scheduledAmountKrw());
      assertEquals("SKIPPED", result.status());
    }
  }

  @Test
  void refusesUnsafeHoldingSecondsBeforeFixingOrPayingSnapshot() throws Exception {
    var fixture = fixture();
    var jdbc = fixture.jdbc;
    jdbc.update("UPDATE plant SET total_issued_units=3000000000001");
    jdbc.update("UPDATE unit_entry SET delta_units=3000000000001 WHERE event_id=10");
    jdbc.update("UPDATE trade SET quantity=3000000000000 WHERE id=1");
    jdbc.update("UPDATE unit_entry SET delta_units=delta_units*3000000000000 WHERE event_id=11");
    assertThrows(SettlementReconciliationException.class, () -> fixture.worker.prepare(1));
    assertEquals(0L, count(jdbc, "SELECT COUNT(*) FROM dividend"));
    assertEquals(0L, count(jdbc, "SELECT COUNT(*) FROM cash_entry"));
    assertEquals(
        0L, count(jdbc, "SELECT COUNT(*) FROM settlement WHERE snapshot_fixed_at IS NOT NULL"));
  }

  @Test
  void rollsBackTheEntireSnapshotWhenGeneratedDividendIdIsUnsafe() throws Exception {
    var fixture = fixture();
    fixture.jdbc.update("ALTER TABLE dividend ALTER COLUMN id RESTART WITH 9007199254740991");
    assertThrows(SettlementReconciliationException.class, () -> fixture.worker.prepare(1));
    assertEquals(0L, count(fixture.jdbc, "SELECT COUNT(*) FROM dividend"));
    assertEquals(
        0L,
        count(fixture.jdbc, "SELECT COUNT(*) FROM settlement WHERE snapshot_fixed_at IS NOT NULL"));
  }

  @Test
  void roundsExactRecurringRecRevenueBeforePayingDividend() throws Exception {
    var fixture = fixture();
    var jdbc = fixture.jdbc;
    jdbc.update(
        "UPDATE plant SET issued_at='2026-11-29 14:00:00',rec_weight=1,total_issued_units=2");
    jdbc.update("UPDATE trade SET account_id=3");
    jdbc.update("UPDATE unit_entry SET delta_units=2 WHERE event_id=10");
    jdbc.update("UPDATE unit_entry SET account_id=3 WHERE account_id=4");
    jdbc.update("UPDATE generation_hourly SET generation_kwh=1500");
    jdbc.update("UPDATE smp_hourly SET price_krw_per_kwh=0");
    var firstHour = LocalDateTime.of(2026, 11, 29, 23, 0);
    for (int hour = 0; hour < 24; hour++) {
      jdbc.update(
          "INSERT INTO generation_hourly VALUES(1,?,0,100,'COMPLETE')", firstHour.plusHours(hour));
      jdbc.update(
          "INSERT INTO smp_hourly VALUES('SEOUL',?,0,101,'COMPLETE')", firstHour.plusHours(hour));
    }
    jdbc.update("UPDATE rec_daily SET average_price_krw=0,trade_volume=2");
    jdbc.update("INSERT INTO rec_daily VALUES('NATIONAL','2026-11-29',1,1,103,'COMPLETE')");

    fixture.runner.run(new DefaultApplicationArguments());

    assertEquals("COMPLETED", status(jdbc, 1));
    assertEquals(1L, count(jdbc, "SELECT rec_revenue_krw FROM settlement"));
    assertEquals(
        new BigDecimal("0.333333333"),
        jdbc.queryForObject("SELECT rec_price_krw FROM settlement", BigDecimal.class));
    assertEquals(1L, count(jdbc, "SELECT paid_amount_krw FROM dividend WHERE account_id=3"));
    assertEquals(1L, balance(jdbc, 3));
  }

  @Test
  void missingPricesAfterEnqueueWaitForDataAndRestartWhenPriceReturns() throws Exception {
    var fixture = fixture();
    var jdbc = fixture.jdbc;
    jdbc.update("UPDATE plant SET rec_weight=1");
    jdbc.update("UPDATE smp_hourly SET data_status='UNAVAILABLE'");

    fixture.runner.run(new DefaultApplicationArguments());

    assertEquals(
        "WAITING_DATA", jdbc.queryForObject("SELECT status FROM settlement", String.class));
    assertEquals("FAILED", status(jdbc, 1));
    assertEquals(
        0L, count(jdbc, "SELECT COUNT(*) FROM operation_log WHERE active_range_key IS NOT NULL"));
    assertEquals(
        "SETTLEMENT_INPUT_MISSING",
        jdbc.queryForObject("SELECT failure_code FROM operation_log", String.class));
    var sources =
        jdbc.queryForObject(
            "SELECT CAST(missing_sources_json AS VARCHAR) FROM settlement", String.class);
    assertTrue(sources.contains("SMP"));
    assertTrue(sources.contains("REC"));
    assertFalse(sources.contains("GENERATION"));
    assertEquals(
        0L, count(jdbc, "SELECT COUNT(*) FROM settlement WHERE snapshot_fixed_at IS NOT NULL"));
    assertEquals(0L, count(jdbc, "SELECT COUNT(*) FROM cash_entry"));

    jdbc.update("UPDATE smp_hourly SET data_status='COMPLETE'");
    jdbc.update("UPDATE rec_daily SET trade_volume=1,average_price_krw=1");
    // The API sets PROCESSING and records the next run after checking that inputs are available.
    jdbc.update("UPDATE settlement SET status='PROCESSING',missing_sources_json=NULL");
    jdbc.update(
        "INSERT INTO operation_log(id,settlement_id,operation_type,status,active_range_key) "
            + "VALUES(2,1,'SETTLEMENT_RUN','QUEUED','SETTLEMENT:1')");
    fixture.runner.run(new DefaultApplicationArguments());

    assertEquals("COMPLETED", status(jdbc, 2));
    assertEquals(1L, count(jdbc, "SELECT COUNT(*) FROM BATCH_JOB_INSTANCE"));
    assertEquals(2L, count(jdbc, "SELECT COUNT(*) FROM BATCH_JOB_EXECUTION"));
    assertEquals(2L, count(jdbc, "SELECT COUNT(*) FROM dividend WHERE status='PAID'"));
  }

  @Test
  void skipsQueuedLegacyPeriodThatEndsAtNextWholeHour() throws Exception {
    var fixture = fixture();
    var jdbc = fixture.jdbc;
    jdbc.update(
        "UPDATE plant SET issued_at=TIMESTAMP '2026-11-30 14:00:00.000001',market_region=NULL");
    jdbc.update("UPDATE settlement SET settlement_duration_seconds=3600");
    jdbc.update("DELETE FROM generation_hourly");

    fixture.runner.run(new DefaultApplicationArguments());

    assertEquals("NO_DIVIDEND", jdbc.queryForObject("SELECT status FROM settlement", String.class));
    assertEquals("COMPLETED", status(jdbc, 1));
    assertEquals(
        1L,
        count(
            jdbc,
            "SELECT COUNT(*) FROM settlement WHERE settlement_duration_seconds=0 AND period_start_at=period_end_at"));
    assertEquals(
        0L,
        count(
            jdbc,
            "SELECT COUNT(*) FROM BATCH_STEP_EXECUTION WHERE STEP_NAME='payMonthlySettlement'"));
    assertEquals(0L, count(jdbc, "SELECT COUNT(*) FROM cash_entry"));
  }

  @Test
  void movesLegacyPartialStartToNextHourBeforeFreezingInputs() throws Exception {
    var fixture = fixture();
    var jdbc = fixture.jdbc;
    jdbc.update("UPDATE plant SET issued_at=TIMESTAMP '2026-11-30 13:30:00'");
    jdbc.update(
        "UPDATE settlement SET period_start_at=TIMESTAMP '2026-11-30 13:30:00',settlement_duration_seconds=5400");

    fixture.runner.run(new DefaultApplicationArguments());

    assertEquals("COMPLETED", status(jdbc, 1));
    assertEquals(3600L, count(jdbc, "SELECT settlement_duration_seconds FROM settlement"));
    assertEquals(2L, count(jdbc, "SELECT COUNT(*) FROM dividend WHERE status='PAID'"));
  }

  @Test
  void proratesFirstHourAndDoesNotAssignRoundingToAZeroGenerationHour() {
    var hour = LocalDateTime.of(2026, 11, 30, 13, 0);
    var rates =
        Map.of(
            hour,
            new SettlementCalculation.Rate(BigDecimal.ONE, BigDecimal.ONE),
            hour.plusHours(1),
            new SettlementCalculation.Rate(BigDecimal.ZERO, BigDecimal.ONE));
    var firstTrade = hour.plusHours(1);
    var result =
        new SettlementCalculation()
            .calculate(
                hour.plusMinutes(30),
                hour.plusHours(2),
                30 * 86_400L,
                1,
                1,
                0,
                BigDecimal.ZERO,
                new SettlementCalculation.RecMarket(BigDecimal.ZERO, 0),
                rates,
                List.of(
                    new SettlementCalculation.Change(firstTrade, 1, 1, -1),
                    new SettlementCalculation.Change(firstTrade, 1, 2, 1)));
    assertEquals(0, new BigDecimal("0.5").compareTo(result.generation()));
    assertEquals(1, result.smp());
    assertEquals(1800, result.platform().unitSeconds());
    assertEquals(0, result.platformAmount());
    assertEquals(1, result.remainder());
    assertEquals(3600, result.users().get(0).unitSeconds());
    assertEquals(0, result.users().get(0).scheduled());
  }

  @Test
  void scalesPositiveCandidatesWithoutLosingAnExactWonAndKeepsExitedHolders() {
    var start = LocalDateTime.of(2026, 11, 30, 13, 0);
    var secondHour = start.plusHours(1);
    var result =
        new SettlementCalculation()
            .calculate(
                start,
                start.plusHours(2),
                30 * 86_400L,
                1,
                2,
                0,
                BigDecimal.ZERO,
                new SettlementCalculation.RecMarket(BigDecimal.ZERO, 0),
                Map.of(
                    start, new SettlementCalculation.Rate(BigDecimal.ONE, BigDecimal.valueOf(300)),
                    secondHour,
                        new SettlementCalculation.Rate(BigDecimal.ONE, BigDecimal.valueOf(-200))),
                List.of(
                    new SettlementCalculation.Change(start, 1, 1, -1),
                    new SettlementCalculation.Change(start, 1, 2, 1),
                    new SettlementCalculation.Change(secondHour, 2, 1, 1),
                    new SettlementCalculation.Change(secondHour, 2, 2, -1)));

    assertEquals(100L, result.income());
    assertEquals(0L, result.platformAmount());
    assertEquals(0L, result.remainder());
    assertEquals(3600L, result.users().get(0).unitSeconds());
    assertEquals(100L, result.users().get(0).scheduled());
  }

  private static String status(JdbcTemplate jdbc, long runId) {
    return jdbc.queryForObject("SELECT status FROM operation_log WHERE id=?", String.class, runId);
  }

  private static long balance(JdbcTemplate jdbc, long accountId) {
    return jdbc.queryForObject("SELECT balance_krw FROM account WHERE id=?", Long.class, accountId);
  }

  private static long count(JdbcTemplate jdbc, String sql) {
    return jdbc.queryForObject(sql, Long.class);
  }
}

package com.sunnytech.batch.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.launch.support.TaskExecutorJobLauncher;
import org.springframework.batch.core.repository.support.JobRepositoryFactoryBean;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class SettlementBatchTest {
  @Test
  void approvedJobInstanceRestartsAndOnlyPaysUnpaidRecipient() throws Exception {
    var db =
        new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    new ResourceDatabasePopulator(
            new ClassPathResource("db/settlement-run.sql"),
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
    var worker = new SettlementWorker(jdbc, manager);
    var configuration = new SettlementJobConfiguration();
    var job = configuration.monthlySettlementJob(jobs, manager, worker);
    var runner = configuration.settlementQueueRunner(launcher, job, worker);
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
                BigDecimal.ZERO,
                rates,
                List.of(
                    new SettlementCalculation.Change(firstTrade, 1, 1, -1),
                    new SettlementCalculation.Change(firstTrade, 1, 2, 1)));
    assertEquals(0, new BigDecimal("0.5").compareTo(result.generation()));
    assertEquals(1, result.smp());
    assertEquals(1800, result.platform().unitSeconds());
    assertEquals(1, result.platformAmount());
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
                BigDecimal.ZERO,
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

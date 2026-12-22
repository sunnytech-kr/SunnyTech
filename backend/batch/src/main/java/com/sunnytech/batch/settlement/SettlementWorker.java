package com.sunnytech.batch.settlement;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.batch.core.BatchStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class SettlementWorker {
  private final JdbcTemplate jdbc;
  private final DividendWriter dividends;
  static final int DEFAULT_BATCH_SIZE = 500;
  static final int DEFAULT_PAYMENT_CHUNK_SIZE = 1;
  private final int paymentChunkSize;
  private final String sqlMode;
  private final TransactionTemplate transaction;
  private final ObjectMapper json = new ObjectMapper();
  private final SettlementCalculation calculation = new SettlementCalculation();

  SettlementWorker(JdbcTemplate jdbc, PlatformTransactionManager manager) {
    this(jdbc, manager, DEFAULT_BATCH_SIZE);
  }

  SettlementWorker(JdbcTemplate jdbc, PlatformTransactionManager manager, int batchSize) {
    this(jdbc, manager, batchSize, DEFAULT_PAYMENT_CHUNK_SIZE);
  }

  SettlementWorker(
      JdbcTemplate jdbc, PlatformTransactionManager manager, int batchSize, int chunkSize) {
    this(jdbc, manager, batchSize, chunkSize, "single");
  }

  @Autowired
  SettlementWorker(
      JdbcTemplate jdbc,
      PlatformTransactionManager manager,
      @Value("${settlement.dividend.batch-size:" + DEFAULT_BATCH_SIZE + "}") int batchSize,
      @Value("${settlement.payment.chunk-size:" + DEFAULT_PAYMENT_CHUNK_SIZE + "}")
          int paymentChunkSize,
      @Value("${settlement.payment.sql-mode:single}") String sqlMode) {
    if (!Set.of("single", "accounts", "cash", "bulk").contains(sqlMode)) {
      throw new IllegalArgumentException("Unknown settlement.payment.sql-mode");
    }
    this.sqlMode = sqlMode;
    if (!Set.of(1, 10, 50, 100, 500).contains(paymentChunkSize)) {
      throw new IllegalArgumentException(
          "settlement.payment.chunk-size must be 1, 10, 50, 100 or 500");
    }
    this.paymentChunkSize = paymentChunkSize;
    this.jdbc = jdbc;
    this.dividends = new DividendWriter(jdbc, batchSize);
    transaction = new TransactionTemplate(manager);
    transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
  }

  record Run(long id, long settlement, long plant, LocalDate month) {}

  private record InterruptedRun(Long executionId, String activeKey) {}

  private record Execution(long id, long instance, BatchStatus status) {}

  private record Period(
      long id,
      long plant,
      LocalDate month,
      LocalDateTime start,
      LocalDateTime end,
      long cutoff,
      boolean fixed,
      long income,
      long paidTotal,
      long platformAmount,
      long remainder,
      String status) {}

  private record Plant(
      String region,
      BigDecimal recWeight,
      Long monthlyCost,
      long issuedUnits,
      LocalDateTime issuedAt) {}

  private record Account(long id, long balance, String kind) {}

  private record Dividend(long id, long account, long scheduled, String status) {}

  private record MarketDay(LocalDate day, BigDecimal price, long volume, long source) {}

  private record InputHour(
      LocalDateTime hour,
      BigDecimal generation,
      BigDecimal smp,
      long generationSource,
      long smpSource) {}

  List<Run> queued() {
    return jdbc.query(
        """
        SELECT o.id,s.id,s.plant_id,s.settlement_month
        FROM operation_log o JOIN settlement s ON s.id=o.settlement_id
        WHERE o.operation_type='SETTLEMENT_RUN' AND o.status='QUEUED' ORDER BY o.id LIMIT 100
        """,
        (rs, row) ->
            new Run(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getObject(4, LocalDate.class)));
  }

  boolean claim(Run run) {
    return Boolean.TRUE.equals(
        transaction.execute(
            tx -> {
              Period period = lockPeriod(run.settlement);
              boolean fixedRetry = period.fixed && period.status.equals("FAILED");
              if (!fixedRetry
                  && !period.status.equals("PROCESSING")
                  && !period.status.equals("READY")) {
                return false;
              }
              boolean claimed =
                  jdbc.update(
                          """
          UPDATE operation_log SET status='PROCESSING',started_at=UTC_TIMESTAMP(6)
          WHERE id=? AND operation_type='SETTLEMENT_RUN' AND status='QUEUED'
          """,
                          run.id)
                      == 1;
              if (claimed && fixedRetry) {
                jdbc.update("UPDATE settlement SET status='READY' WHERE id=?", period.id);
              }
              return claimed;
            }));
  }

  boolean requeueUnlaunchedRun(long runId) {
    return Boolean.TRUE.equals(
        transaction.execute(
            tx ->
                jdbc.update(
                        """
                  UPDATE operation_log
                  SET status='QUEUED',started_at=NULL
                  WHERE id=? AND operation_type='SETTLEMENT_RUN' AND status='PROCESSING'
                    AND active_range_key IS NOT NULL AND job_execution_id IS NULL
                    AND started_at <= TIMESTAMPADD(MINUTE,-5,UTC_TIMESTAMP(6))
                    AND NOT EXISTS (
                      SELECT 1 FROM BATCH_JOB_EXECUTION_PARAMS p
                      WHERE p.PARAMETER_NAME='runId' AND p.PARAMETER_VALUE=?
                    )
                  """,
                        runId,
                        Long.toString(runId))
                    == 1));
  }

  boolean recoverInterruptedRun(long runId) {
    return Boolean.TRUE.equals(
        transaction.execute(
            tx -> {
              var settlements =
                  jdbc.queryForList(
                      "SELECT settlement_id FROM operation_log WHERE id=? AND operation_type='SETTLEMENT_RUN'",
                      Long.class,
                      runId);
              if (settlements.isEmpty()) {
                return false;
              }
              Period period = lockPeriod(settlements.get(0));
              var operations =
                  jdbc.query(
                      """
                      SELECT job_execution_id,active_range_key FROM operation_log
                      WHERE id=? AND status='PROCESSING' FOR UPDATE
                      """,
                      (rs, row) -> new InterruptedRun(rs.getObject(1, Long.class), rs.getString(2)),
                      runId);
              if (operations.isEmpty()
                  || !("SETTLEMENT:" + period.id).equals(operations.get(0).activeKey)) {
                return false;
              }
              var execution = interruptedExecution(runId, period, operations.get(0).executionId);
              boolean finalized =
                  period.status.equals("COMPLETED") || period.status.equals("NO_DIVIDEND");
              if (execution == null
                  || (!execution.status.isRunning()
                      && execution.status != BatchStatus.FAILED
                      && execution.status != BatchStatus.STOPPED
                      && !(finalized && execution.status == BatchStatus.COMPLETED))) {
                return false;
              }
              // The operator has stopped the original worker. Locking the operation also
              // serializes recovery attempts and prevents a concurrent API request from retrying
              // early.
              finishInterruptedExecution(execution, finalized);
              jdbc.update(
                  "UPDATE operation_log SET job_execution_id=? WHERE id=?", execution.id, runId);
              finishOperationFailure(runId, period, "BATCH_EXECUTION_FAILED");
              return true;
            }));
  }

  private Execution interruptedExecution(long runId, Period period, Long linkedExecution) {
    var matches =
        jdbc.query(
            """
            SELECT e.JOB_EXECUTION_ID,e.JOB_INSTANCE_ID,e.STATUS
            FROM BATCH_JOB_EXECUTION e JOIN BATCH_JOB_INSTANCE i ON i.JOB_INSTANCE_ID=e.JOB_INSTANCE_ID
            WHERE i.JOB_NAME='monthlySettlement'
              AND EXISTS (SELECT 1 FROM BATCH_JOB_EXECUTION_PARAMS p
                          WHERE p.JOB_EXECUTION_ID=e.JOB_EXECUTION_ID AND p.PARAMETER_NAME='runId' AND p.PARAMETER_VALUE=?)
              AND EXISTS (SELECT 1 FROM BATCH_JOB_EXECUTION_PARAMS p
                          WHERE p.JOB_EXECUTION_ID=e.JOB_EXECUTION_ID AND p.PARAMETER_NAME='settlementId' AND p.PARAMETER_VALUE=?)
              AND EXISTS (SELECT 1 FROM BATCH_JOB_EXECUTION_PARAMS p
                          WHERE p.JOB_EXECUTION_ID=e.JOB_EXECUTION_ID AND p.PARAMETER_NAME='plantId' AND p.PARAMETER_VALUE=?)
              AND EXISTS (SELECT 1 FROM BATCH_JOB_EXECUTION_PARAMS p
                          WHERE p.JOB_EXECUTION_ID=e.JOB_EXECUTION_ID AND p.PARAMETER_NAME='settlementMonth' AND p.PARAMETER_VALUE=?)
            FOR UPDATE
            """,
            (rs, row) ->
                new Execution(rs.getLong(1), rs.getLong(2), BatchStatus.valueOf(rs.getString(3))),
            Long.toString(runId),
            Long.toString(period.id),
            Long.toString(period.plant),
            YearMonth.from(period.month).toString());
    if (matches.size() != 1) {
      return null;
    }
    Execution execution = matches.get(0);
    if ((linkedExecution != null && linkedExecution != execution.id)
        || scalar(
                """
                SELECT COUNT(*) FROM BATCH_JOB_EXECUTION WHERE JOB_INSTANCE_ID=?
                  AND (JOB_EXECUTION_ID>? OR (JOB_EXECUTION_ID<>? AND STATUS IN ('STARTING','STARTED','STOPPING')))
                """,
                execution.instance,
                execution.id,
                execution.id)
            != 0) {
      return null;
    }
    return execution;
  }

  private void finishInterruptedExecution(Execution execution, boolean finalized) {
    String status = finalized ? "COMPLETED" : "FAILED";
    jdbc.update(
        """
        UPDATE BATCH_STEP_EXECUTION
        SET STATUS=?, EXIT_CODE=?, END_TIME=UTC_TIMESTAMP(6), LAST_UPDATED=UTC_TIMESTAMP(6), VERSION=VERSION+1
        WHERE JOB_EXECUTION_ID=? AND STATUS IN ('STARTING','STARTED','STOPPING')
        """,
        status,
        status,
        execution.id);
    if (execution.status.isRunning()) {
      jdbc.update(
          """
          UPDATE BATCH_JOB_EXECUTION
          SET STATUS=?, EXIT_CODE=?, END_TIME=UTC_TIMESTAMP(6), LAST_UPDATED=UTC_TIMESTAMP(6), VERSION=VERSION+1
          WHERE JOB_EXECUTION_ID=?
          """,
          status,
          status,
          execution.id);
    }
  }

  void recordExecution(long runId, long execution) {
    jdbc.update(
        "UPDATE operation_log SET job_execution_id=? WHERE id=? AND status='PROCESSING'",
        execution,
        runId);
  }

  boolean prepare(long settlementId) {
    return Boolean.TRUE.equals(
        transaction.execute(
            tx -> {
              Period stored = lockPeriod(settlementId);
              if (stored.fixed) {
                return true;
              }
              Plant plant =
                  jdbc.queryForObject(
                      """
          SELECT market_region,rec_weight,monthly_cost_krw,total_issued_units,issued_at
          FROM plant WHERE id=?
          """,
                      (rs, row) ->
                          new Plant(
                              rs.getString(1),
                              rs.getBigDecimal(2),
                              rs.getObject(3, Long.class),
                              rs.getLong(4),
                              rs.getObject(5, LocalDateTime.class)),
                      stored.plant);
              if (plant == null || plant.issuedAt == null) {
                throw new SettlementInputsMissingException(List.of("PLANT_CONFIG"));
              }
              Period period = alignPendingPeriod(stored, plant.issuedAt);
              if (period.start.equals(period.end)) {
                return false;
              }
              if (plant.region == null
                  || plant.region.isBlank()
                  || plant.recWeight == null
                  || plant.recWeight.signum() < 0
                  || plant.monthlyCost == null
                  || plant.monthlyCost < 0) {
                throw new SettlementInputsMissingException(List.of("PLANT_CONFIG"));
              }
              long platform = accountFor(period.plant, "TRADING");
              List<Long> issue =
                  jdbc.queryForList(
                      """
          SELECT u.delta_units FROM unit_entry u JOIN ledger_event e ON e.id=u.event_id
          WHERE e.kind='ISSUE' AND e.issued_plant_id=? AND u.plant_id=? AND u.account_id=?
          """,
                      Long.class,
                      period.plant,
                      period.plant,
                      platform);
              if (!issue.equals(List.of(plant.issuedUnits))) {
                throw new SettlementReconciliationException(
                    "Issuance ledger reconciliation failed");
              }
              var changes =
                  jdbc.query(
                      """
          SELECT t.executed_at,t.trade_seq,u.account_id,u.delta_units
          FROM trade t JOIN ledger_event e ON e.trade_id=t.id
          JOIN unit_entry u ON u.event_id=e.id AND u.plant_id=t.plant_id
          WHERE t.plant_id=? AND t.trade_seq<=?
            AND ((t.side='BUY' AND ((u.account_id=t.account_id AND u.delta_units=t.quantity)
                    OR (u.account_id=? AND u.delta_units=-t.quantity)))
                 OR (t.side='REDEEM' AND ((u.account_id=t.account_id AND u.delta_units=-t.quantity)
                    OR (u.account_id=? AND u.delta_units=t.quantity))))
          ORDER BY t.trade_seq,u.account_id
          """,
                      (rs, row) ->
                          new SettlementCalculation.Change(
                              rs.getObject(1, LocalDateTime.class),
                              rs.getLong(2),
                              rs.getLong(3),
                              rs.getLong(4)),
                      period.plant,
                      period.cutoff,
                      platform,
                      platform);
              long count =
                  scalar(
                      "SELECT COUNT(*) FROM trade WHERE plant_id=? AND trade_seq<=?",
                      period.plant,
                      period.cutoff);
              if (count != period.cutoff || changes.size() != Math.multiplyExact(count, 2L)) {
                throw new SettlementReconciliationException("Incomplete trade ledger");
              }
              LocalDateTime kstStart = period.start.plusHours(9);
              LocalDateTime kstEnd = period.end.plusHours(9);
              LocalDate firstDay = kstStart.toLocalDate();
              LocalDate endDay = kstEnd.toLocalDate();
              List<InputHour> inputs =
                  jdbc
                      .query(
                          """
          SELECT g.hour_at,g.generation_kwh,p.price_krw_per_kwh,g.import_log_id,p.import_log_id
          FROM generation_hourly g JOIN smp_hourly p ON p.hour_at=g.hour_at AND p.market_region=?
          WHERE g.plant_id=? AND g.hour_at>=? AND g.hour_at<?
            AND g.data_status='COMPLETE' AND g.generation_kwh IS NOT NULL
            AND p.data_status='COMPLETE' AND p.price_krw_per_kwh IS NOT NULL
          ORDER BY g.hour_at
          """,
                          (rs, row) ->
                              new InputHour(
                                  rs.getObject(1, LocalDateTime.class),
                                  rs.getBigDecimal(2),
                                  rs.getBigDecimal(3),
                                  rs.getLong(4),
                                  rs.getLong(5)),
                          plant.region,
                          period.plant,
                          kstStart,
                          kstEnd)
                      .stream()
                      .filter(input -> input.hour.equals(input.hour.truncatedTo(ChronoUnit.HOURS)))
                      .toList();
              List<MarketDay> days =
                  jdbc.query(
                      """
          SELECT trade_date,average_price_krw,trade_volume,import_log_id
          FROM rec_daily r
          WHERE (r.market_region = 'NATIONAL' OR
                (r.market_region = ? AND NOT EXISTS (
                  SELECT 1 FROM rec_daily n
                  WHERE n.trade_date = r.trade_date AND n.market_region = 'NATIONAL'
                ))) AND trade_date>=? AND trade_date<?
            AND data_status='COMPLETE' AND trade_volume IS NOT NULL AND trade_volume>=0
            AND (trade_volume=0 OR (average_price_krw IS NOT NULL AND average_price_krw>=0))
          ORDER BY trade_date
          """,
                      (rs, row) ->
                          new MarketDay(
                              rs.getObject(1, LocalDate.class),
                              rs.getBigDecimal(2),
                              rs.getLong(3),
                              rs.getLong(4)),
                      plant.region,
                      firstDay,
                      endDay);
              var missing =
                  missingHourlyInputs(period.plant, plant.region, kstStart, kstEnd, inputs);
              Map<LocalDateTime, SettlementCalculation.Rate> rates = new TreeMap<>();
              inputs.forEach(
                  input ->
                      rates.put(
                          input.hour.minusHours(9),
                          new SettlementCalculation.Rate(input.generation, input.smp)));
              BigDecimal turnover = BigDecimal.ZERO;
              long volume = 0;
              for (MarketDay day : days) {
                volume = Math.addExact(volume, day.volume);
                if (day.volume > 0) {
                  turnover = turnover.add(day.price.multiply(BigDecimal.valueOf(day.volume)));
                }
              }
              if (days.size() != ChronoUnit.DAYS.between(firstDay, endDay)
                  || (volume == 0
                      && plant.recWeight.signum() > 0
                      && (inputs.stream().anyMatch(input -> input.generation.signum() > 0)
                          || (missing.contains("SMP")
                              && hasGeneration(period.plant, kstStart, kstEnd))))) {
                missing.add("REC");
              }
              if (!missing.isEmpty()) {
                throw new SettlementInputsMissingException(missing);
              }
              long fullMonthSeconds = YearMonth.from(period.month).lengthOfMonth() * 86400L;
              var result =
                  calculation.calculate(
                      period.start,
                      period.end,
                      fullMonthSeconds,
                      platform,
                      plant.issuedUnits,
                      plant.monthlyCost,
                      plant.recWeight,
                      new SettlementCalculation.RecMarket(turnover, volume),
                      rates,
                      changes);
              long duration = ChronoUnit.SECONDS.between(period.start, period.end);
              BigDecimal smpRaw =
                  inputs.stream()
                      .map(input -> input.generation.multiply(input.smp))
                      .reduce(BigDecimal.ZERO, BigDecimal::add);
              BigDecimal weightedSmp =
                  result.generation().signum() == 0
                      ? null
                      : smpRaw.divide(result.generation(), 9, RoundingMode.HALF_UP);
              // Snapshot integer fields are consumed as JSON numbers by dividend clients.
              requireSafeId(period.id);
              requireSafeId(period.plant);
              requireSafeIntegers(
                  duration,
                  plant.issuedUnits,
                  result.smp(),
                  result.rec(),
                  result.cost(),
                  result.income());
              dividends.write(period.id, result.users());
              if (!result.users().isEmpty()) {
                requireSafeId(
                    scalar("SELECT MAX(id) FROM dividend WHERE settlement_id=?", period.id));
              }
              jdbc.update(
                  """
          UPDATE settlement SET settlement_duration_seconds=?,generation_kwh=?,weighted_smp_price=?,
            smp_revenue_krw=?,rec_quantity=?,rec_price_krw=?,rec_revenue_krw=?,total_revenue_krw=?,
            operating_cost_krw=?,operating_pnl_krw=?,distributable_income_krw=?,total_issued_units=?,
            platform_unit_seconds=?,platform_allocated_pnl_krw=?,allocation_factor=?,
            platform_amount_krw=?,rounding_remainder_krw=?,data_as_of=UTC_TIMESTAMP(6),inputs_json=?,
            snapshot_fixed_at=UTC_TIMESTAMP(6),missing_sources_json=NULL,status='READY'
          WHERE id=? AND snapshot_fixed_at IS NULL
          """,
                  duration,
                  result.generation().setScale(9, RoundingMode.HALF_UP),
                  weightedSmp,
                  result.smp(),
                  result.recQuantity().setScale(9, RoundingMode.HALF_UP),
                  result.recPrice(),
                  result.rec(),
                  Math.addExact(result.smp(), result.rec()),
                  result.cost(),
                  Math.subtractExact(Math.addExact(result.smp(), result.rec()), result.cost()),
                  result.income(),
                  plant.issuedUnits,
                  result.platform().unitSeconds(),
                  result.platform().pnl(),
                  result.factor(),
                  result.platformAmount(),
                  result.remainder(),
                  manifest(inputs, days, plant),
                  period.id);
              return true;
            }));
  }

  private Period alignPendingPeriod(Period period, LocalDateTime issuedAt) {
    // The first-hour boundary is the same in UTC and KST, whose offset is a whole hour.
    var issueHour = issuedAt.truncatedTo(ChronoUnit.HOURS);
    var effectiveIssue = issuedAt.equals(issueHour) ? issueHour : issueHour.plusHours(1);
    var monthStart = period.month.atStartOfDay().minusHours(9);
    var start = effectiveIssue.isAfter(monthStart) ? effectiveIssue : monthStart;
    if (start.isAfter(period.end)) {
      throw new IllegalStateException("Issuance is outside the settlement period");
    }
    if (start.equals(period.end)) {
      jdbc.update(
          """
          UPDATE settlement SET period_start_at=?,settlement_duration_seconds=0,status='NO_DIVIDEND',
            completed_at=UTC_TIMESTAMP(6),missing_sources_json=NULL WHERE id=?
          """,
          start,
          period.id);
    } else if (!start.equals(period.start)) {
      jdbc.update(
          "UPDATE settlement SET period_start_at=?,settlement_duration_seconds=? WHERE id=?",
          start,
          ChronoUnit.SECONDS.between(start, period.end),
          period.id);
    }
    return new Period(
        period.id,
        period.plant,
        period.month,
        start,
        period.end,
        period.cutoff,
        period.fixed,
        period.income,
        period.paidTotal,
        period.platformAmount,
        period.remainder,
        period.status);
  }

  private List<String> missingHourlyInputs(
      long plant, String region, LocalDateTime start, LocalDateTime end, List<InputHour> inputs) {
    var missing = new ArrayList<String>();
    var joinedHours = new HashSet<>(inputs.stream().map(InputHour::hour).toList());
    if (coversHours(joinedHours, start, end)) {
      return missing;
    }
    var generationHours =
        jdbc.queryForList(
            """
        SELECT hour_at FROM generation_hourly WHERE plant_id=? AND hour_at>=? AND hour_at<?
          AND data_status='COMPLETE' AND generation_kwh IS NOT NULL
        """,
            LocalDateTime.class,
            plant,
            start,
            end);
    if (!coversHours(new HashSet<>(generationHours), start, end)) {
      missing.add("GENERATION");
    }
    var smpHours =
        jdbc.queryForList(
            """
        SELECT hour_at FROM smp_hourly WHERE market_region=? AND hour_at>=? AND hour_at<?
          AND data_status='COMPLETE' AND price_krw_per_kwh IS NOT NULL
        """,
            LocalDateTime.class,
            region,
            start,
            end);
    if (!coversHours(new HashSet<>(smpHours), start, end)) {
      missing.add("SMP");
    }
    return missing;
  }

  private static boolean coversHours(
      Set<LocalDateTime> hours, LocalDateTime start, LocalDateTime end) {
    for (var hour = start; hour.isBefore(end); hour = hour.plusHours(1)) {
      if (!hours.contains(hour)) {
        return false;
      }
    }
    return true;
  }

  private boolean hasGeneration(long plant, LocalDateTime start, LocalDateTime end) {
    return jdbc
        .queryForList(
            """
            SELECT hour_at FROM generation_hourly WHERE plant_id=? AND hour_at>=? AND hour_at<?
              AND data_status='COMPLETE' AND generation_kwh>0
            """,
            LocalDateTime.class,
            plant,
            start,
            end)
        .stream()
        .anyMatch(hour -> hour.equals(hour.truncatedTo(ChronoUnit.HOURS)));
  }

  private record PaymentTarget(long id, long account) {}

  void pay(long settlementId) {
    transaction.executeWithoutResult(tx -> fund(lockPeriod(settlementId)));
    while (true) {
      List<PaymentTarget> batch =
          transaction.execute(
              tx ->
                  jdbc.query(
                      """
          SELECT id,account_id FROM dividend
          WHERE settlement_id=? AND scheduled_amount_krw>0 AND status<>'PAID'
          ORDER BY account_id LIMIT ?
          """,
                      (rs, row) -> new PaymentTarget(rs.getLong(1), rs.getLong(2)),
                      settlementId,
                      Math.max(100, paymentChunkSize)));
      if (batch.isEmpty()) {
        break;
      }
      for (int start = 0; start < batch.size(); start += paymentChunkSize) {
        payChunk(
            settlementId, batch.subList(start, Math.min(start + paymentChunkSize, batch.size())));
      }
    }
    transaction.executeWithoutResult(tx -> finish(lockPeriod(settlementId)));
  }

  private void payChunk(long settlementId, List<PaymentTarget> chunk) {
    for (int attempt = 1; ; attempt++) {
      try {
        payChunkOnce(settlementId, chunk, attempt < 3);
        return;
      } catch (org.springframework.dao.CannotAcquireLockException contention) {
        if (attempt >= 3) {
          throw contention;
        }
        // A recipient may own two plants. Retry only after the entire chunk rolled back.
      }
    }
  }

  private void payChunkOnce(long settlementId, List<PaymentTarget> chunk, boolean canRetry) {
    // Only a payOne failure identifies a recipient. A commit failure affects the entire chunk.
    class PaymentFailure extends RuntimeException {
      final long id;

      PaymentFailure(long id, RuntimeException cause) {
        super(cause);
        this.id = id;
      }
    }
    try {
      transaction.executeWithoutResult(
          tx -> {
            Period period = lockPeriod(settlementId);
            PaymentChunk payments = new PaymentChunk();
            if (!sqlMode.equals("single")) {
              payments.lock(period, chunk);
            } else if (chunk.size() > 1) {
              // Acquire lower IDs before payOne takes the shared business account lock.
              long business = accountFor(period.plant, "BUSINESS");
              for (PaymentTarget target : chunk) {
                if (target.account >= business) {
                  break;
                }
                lockAccount(target.account);
              }
            }
            long paid = period.paidTotal;
            for (PaymentTarget target : chunk) {
              try {
                paid = payOne(period, target.id, paid, payments);
              } catch (RuntimeException failure) {
                throw new PaymentFailure(target.id, failure);
              }
            }
            payments.flush();
            if (paid != period.paidTotal
                && jdbc.update(
                        "UPDATE settlement SET paid_total_krw=? WHERE id=? AND paid_total_krw=?",
                        paid,
                        settlementId,
                        period.paidTotal)
                    != 1) {
              throw new SettlementReconciliationException("Settlement paid total update failed");
            }
          });
    } catch (PaymentFailure failure) {
      if (canRetry
          && failure.getCause()
              instanceof org.springframework.dao.CannotAcquireLockException contention) {
        throw contention;
      }
      transaction.executeWithoutResult(
          tx -> {
            lockPeriod(settlementId);
            jdbc.update(
                """
                UPDATE dividend SET status='FAILED',failure_code='DIVIDEND_PAYMENT_FAILED'
                WHERE id=? AND settlement_id=? AND status<>'PAID'
                """,
                failure.id,
                settlementId);
          });
      throw (RuntimeException) failure.getCause();
    }
  }

  void complete(Run run) {
    transaction.executeWithoutResult(
        tx -> {
          Period period = lockPeriod(run.settlement);
          if (!period.status.equals("COMPLETED") && !period.status.equals("NO_DIVIDEND")) {
            throw new IllegalStateException("Job completed without a final settlement");
          }
          jdbc.update(
              """
          UPDATE operation_log SET status='COMPLETED',completed_at=UTC_TIMESTAMP(6),active_range_key=NULL
          WHERE id=? AND status='PROCESSING'
          """,
              run.id);
        });
  }

  void fail(Run run, String code) {
    transaction.executeWithoutResult(
        tx -> finishOperationFailure(run.id, lockPeriod(run.settlement), code));
  }

  void waitForInputs(Run run, List<String> missingSources) {
    transaction.executeWithoutResult(
        tx -> {
          Period period = lockPeriod(run.settlement);
          if (period.fixed) {
            throw new IllegalStateException("Settlement inputs already fixed");
          }
          String missing;
          try {
            missing = json.writeValueAsString(missingSources);
          } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Cannot serialize missing settlement sources", failure);
          }
          int finished =
              jdbc.update(
                  """
          UPDATE operation_log SET status='FAILED',failure_code='SETTLEMENT_INPUT_MISSING',
            completed_at=UTC_TIMESTAMP(6),active_range_key=NULL WHERE id=? AND status='PROCESSING'
          """,
                  run.id);
          if (finished == 1) {
            jdbc.update(
                "UPDATE settlement SET status='WAITING_DATA',missing_sources_json=? WHERE id=?",
                missing,
                period.id);
          }
        });
  }

  private void finishOperationFailure(long runId, Period period, String code) {
    if (period.status.equals("COMPLETED") || period.status.equals("NO_DIVIDEND")) {
      jdbc.update(
          """
            UPDATE operation_log SET status='COMPLETED',completed_at=UTC_TIMESTAMP(6),active_range_key=NULL
            WHERE id=? AND status='PROCESSING'
            """,
          runId);
      return;
    }
    long paid =
        scalar("SELECT COUNT(*) FROM dividend WHERE settlement_id=? AND status='PAID'", period.id);
    jdbc.update("UPDATE settlement SET status='FAILED' WHERE id=?", period.id);
    jdbc.update(
        """
          UPDATE operation_log SET status=?,failure_code=?,completed_at=UTC_TIMESTAMP(6),
            active_range_key=NULL WHERE id=? AND status='PROCESSING'
          """,
        paid > 0 ? "PARTIAL_FAILED" : "FAILED",
        code,
        runId);
  }

  private void fund(Period period) {
    if (!period.fixed) {
      throw new IllegalStateException("Settlement snapshot missing");
    }
    checkPlan(period);
    long business = accountFor(period.plant, "BUSINESS");
    Account account = lockAccount(business);
    long existing = actualFunding(period, business);
    if (existing == 0 && period.income > 0) {
      long event =
          insert(
              """
          INSERT INTO ledger_event(kind,settlement_id,created_at)
          VALUES ('GENERATION_REVENUE',?,UTC_TIMESTAMP(6))
          """,
              period.id);
      applyCash(event, account, period.income);
    } else if (existing != period.income) {
      throw new SettlementReconciliationException("Settlement funding reconciliation failed");
    }
    jdbc.update(
        "UPDATE settlement SET status='PROCESSING' WHERE id=? AND status<>'COMPLETED' AND status<>'NO_DIVIDEND'",
        period.id);
  }

  private static String placeholders(int count) {
    return String.join(",", Collections.nCopies(count, "?"));
  }

  // Local to a locked settlement transaction. Each cash entry keeps its own running balance.
  private final class PaymentChunk {
    private final Map<Long, Account> accounts = new TreeMap<>();
    private final List<Long> entries = new ArrayList<>();
    private final List<Long> paidIds = new ArrayList<>();
    private long businessId;

    void lock(Period period, List<PaymentTarget> targets) {
      businessId = accountFor(period.plant, "BUSINESS");
      var ids = new java.util.TreeSet<Long>();
      ids.add(businessId);
      for (PaymentTarget target : targets) {
        ids.add(target.account);
      }
      // MySQL must traverse the primary key, not sort rows after locking a secondary index.
      String sql =
          "SELECT id,balance_krw,kind FROM account /*! FORCE INDEX (PRIMARY) */ WHERE id IN ("
              + placeholders(ids.size())
              + ") ORDER BY id FOR UPDATE";
      jdbc.query(
          sql,
          rs -> {
            var account = new Account(rs.getLong(1), rs.getLong(2), rs.getString(3));
            accounts.put(account.id, account);
          },
          ids.toArray());
      if (!accounts.keySet().equals(ids)) {
        throw new IllegalStateException("Missing payment account");
      }
    }

    void post(long event, Account account, long delta) {
      if (sqlMode.equals("single")) {
        applyCash(event, account, delta);
        return;
      }
      long balance = Math.addExact(account.balance, delta);
      accounts.put(account.id, new Account(account.id, balance, account.kind));
      if (sqlMode.equals("accounts")) {
        applyCash(event, account, delta);
        return;
      }
      if (!sqlMode.equals("bulk")) {
        jdbc.update(
            "UPDATE account SET balance_krw=?,updated_at=UTC_TIMESTAMP(6) WHERE id=?",
            balance,
            account.id);
      }
      Collections.addAll(entries, event, account.id, delta, balance);
    }

    void flush() {
      if (entries.isEmpty()) {
        return;
      }
      int count = entries.size() / 4;
      String values = String.join(",", Collections.nCopies(count, "(?,?,?,?,UTC_TIMESTAMP(6))"));
      if (jdbc.update(
              "INSERT INTO cash_entry(event_id,account_id,delta_krw,balance_after_krw,created_at) VALUES "
                  + values,
              entries.toArray())
          != count) {
        throw new SettlementReconciliationException("Incomplete cash entries");
      }
      if (!sqlMode.equals("bulk")) {
        return;
      }
      var args = new ArrayList<Long>();
      for (Account a : accounts.values()) {
        Collections.addAll(args, a.id, a.balance);
      }
      args.addAll(accounts.keySet());
      String branches = " WHEN ? THEN ?".repeat(accounts.size());
      if (jdbc.update(
              "UPDATE account SET balance_krw=CASE id"
                  + branches
                  + " END,updated_at=UTC_TIMESTAMP(6) WHERE id IN ("
                  + placeholders(accounts.size())
                  + ")",
              args.toArray())
          != accounts.size()) {
        throw new SettlementReconciliationException("Incomplete payment balances");
      }
      if (jdbc.update(
              "UPDATE dividend SET status='PAID',paid_amount_krw=scheduled_amount_krw,"
                  + "paid_at=UTC_TIMESTAMP(6),failure_code=NULL WHERE status<>'PAID' AND id IN ("
                  + placeholders(paidIds.size())
                  + ")",
              paidIds.toArray())
          != paidIds.size()) {
        throw new SettlementReconciliationException("Incomplete dividend payments");
      }
    }
  }

  private long payOne(Period period, long dividendId, long paid, PaymentChunk payments) {
    Dividend item =
        jdbc.queryForObject(
            """
        SELECT id,account_id,scheduled_amount_krw,status FROM dividend WHERE id=? AND settlement_id=?
        """,
            (rs, row) -> new Dividend(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4)),
            dividendId,
            period.id);
    if (item == null || item.status.equals("PAID")) {
      return paid;
    }
    Account user;
    Account business;
    if (sqlMode.equals("single")) {
      long businessId = accountFor(period.plant, "BUSINESS");
      Account first = lockAccount(Math.min(item.account, businessId));
      Account second = lockAccount(Math.max(item.account, businessId));
      user = first.id == item.account ? first : second;
      business = first.id == businessId ? first : second;
    } else {
      user = payments.accounts.get(item.account);
      business = payments.accounts.get(payments.businessId);
    }
    if (!user.kind.equals("USER")
        || !business.kind.equals("BUSINESS")
        || item.scheduled <= 0
        || business.balance < item.scheduled) {
      throw new IllegalStateException("Invalid dividend payment");
    }
    long nextPaid = Math.addExact(paid, item.scheduled);
    if (nextPaid > period.income) {
      throw new IllegalStateException("Payment exceeds this month's funds");
    }
    long event =
        insert(
            """
        INSERT INTO ledger_event(kind,dividend_id,created_at)
        VALUES ('DIVIDEND',?,UTC_TIMESTAMP(6))
        """,
            item.id);
    payments.post(event, business, -item.scheduled);
    payments.post(event, user, item.scheduled);
    if (sqlMode.equals("bulk")) {
      payments.paidIds.add(item.id);
      return nextPaid;
    }
    jdbc.update(
        """
        UPDATE dividend SET status='PAID',paid_amount_krw=?,paid_at=UTC_TIMESTAMP(6),failure_code=NULL WHERE id=?
        """,
        item.scheduled,
        item.id);
    return nextPaid;
  }

  private void finish(Period period) {
    checkPlan(period);
    long business = accountFor(period.plant, "BUSINESS");
    if (actualFunding(period, business) != period.income) {
      throw new SettlementReconciliationException("Settlement funding reconciliation failed");
    }
    long invalid =
        scalar(
            """
        SELECT COUNT(*) FROM dividend d
        WHERE d.settlement_id=? AND d.scheduled_amount_krw>0 AND (
          d.status<>'PAID' OR d.paid_amount_krw<>d.scheduled_amount_krw OR
          2 <> (SELECT COUNT(*) FROM ledger_event e JOIN cash_entry c ON c.event_id=e.id
            WHERE e.kind='DIVIDEND' AND e.dividend_id=d.id) OR
          2 <> (SELECT COUNT(*) FROM ledger_event e JOIN cash_entry c ON c.event_id=e.id
            WHERE e.kind='DIVIDEND' AND e.dividend_id=d.id AND
             ((c.account_id=d.account_id AND c.delta_krw=d.paid_amount_krw) OR
              (c.account_id=? AND c.delta_krw=-d.paid_amount_krw))))
        """,
            period.id,
            business);
    if (invalid != 0) {
      throw new SettlementReconciliationException("Dividend payment reconciliation failed");
    }
    long recipients =
        scalar(
            "SELECT COUNT(*) FROM dividend WHERE settlement_id=? AND scheduled_amount_krw>0",
            period.id);
    jdbc.update(
        "UPDATE settlement SET status=?,completed_at=UTC_TIMESTAMP(6) WHERE id=?",
        recipients == 0 ? "NO_DIVIDEND" : "COMPLETED",
        period.id);
  }

  private void checkPlan(Period period) {
    long scheduled =
        scalar(
            "SELECT COALESCE(SUM(scheduled_amount_krw),0) FROM dividend WHERE settlement_id=?",
            period.id);
    // Reconcile only at payment start (including restarts) and before completion.
    long actualPaid =
        scalar(
            "SELECT COALESCE(SUM(paid_amount_krw),0) FROM dividend WHERE settlement_id=? AND status='PAID'",
            period.id);
    if (period.paidTotal != actualPaid || actualPaid > scheduled) {
      throw new SettlementReconciliationException("Settlement paid total reconciliation failed");
    }
    if (Math.addExact(scheduled, Math.addExact(period.platformAmount, period.remainder))
        != period.income) {
      throw new SettlementReconciliationException("Dividend plan reconciliation failed");
    }
    long discrepancies =
        scalar(
            """
        SELECT COUNT(*) FROM settlement s WHERE s.id=? AND
          (CAST(s.total_issued_units AS DECIMAL(38,0))*s.settlement_duration_seconds <>
            s.platform_unit_seconds + (SELECT COALESCE(SUM(d.holding_unit_seconds),0)
              FROM dividend d WHERE d.settlement_id=s.id)
           OR s.platform_allocated_pnl_krw + (SELECT COALESCE(SUM(d.allocated_pnl_krw),0)
              FROM dividend d WHERE d.settlement_id=s.id) <> s.operating_pnl_krw)
        """,
            period.id);
    if (discrepancies > 0) {
      throw new SettlementReconciliationException(
          "Stored settlement snapshot reconciliation failed");
    }
  }

  private long actualFunding(Period period, long business) {
    return scalar(
        """
        SELECT COALESCE(SUM(c.delta_krw),0) FROM ledger_event e
        JOIN cash_entry c ON c.event_id=e.id AND c.account_id=?
        WHERE e.kind='GENERATION_REVENUE' AND e.settlement_id=?
        """,
        business,
        period.id);
  }

  static void requireSafeIntegers(long... values) {
    final long max = 9_007_199_254_740_991L;
    for (long value : values) {
      if (value < -max || value > max) {
        throw new SettlementReconciliationException(
            "Dividend snapshot exceeds JSON safe integer range");
      }
    }
  }

  private static void requireSafeId(long id) {
    if (id <= 0)
      throw new SettlementReconciliationException("Invalid dividend snapshot identifier");
    requireSafeIntegers(id);
  }

  private Period lockPeriod(long id) {
    return jdbc.queryForObject(
        """
        SELECT id,plant_id,settlement_month,period_start_at,period_end_at,cutoff_trade_seq,
          snapshot_fixed_at,distributable_income_krw,paid_total_krw,platform_amount_krw,
          rounding_remainder_krw,status
        FROM settlement WHERE id=? FOR UPDATE
        """,
        (rs, row) ->
            new Period(
                rs.getLong(1),
                rs.getLong(2),
                rs.getObject(3, LocalDate.class),
                rs.getObject(4, LocalDateTime.class),
                rs.getObject(5, LocalDateTime.class),
                rs.getLong(6),
                rs.getObject(7) != null,
                rs.getLong(8),
                rs.getLong(9),
                rs.getLong(10),
                rs.getLong(11),
                rs.getString(12)),
        id);
  }

  private Account lockAccount(long id) {
    return jdbc.queryForObject(
        "SELECT id,balance_krw,kind FROM account WHERE id=? FOR UPDATE",
        (rs, row) -> new Account(rs.getLong(1), rs.getLong(2), rs.getString(3)),
        id);
  }

  private long accountFor(long plant, String kind) {
    return scalar("SELECT id FROM account WHERE plant_id=? AND kind=?", plant, kind);
  }

  private void applyCash(long event, Account account, long delta) {
    long balance = Math.addExact(account.balance, delta);
    jdbc.update(
        "UPDATE account SET balance_krw=?,updated_at=UTC_TIMESTAMP(6) WHERE id=?",
        balance,
        account.id);
    jdbc.update(
        """
        INSERT INTO cash_entry(event_id,account_id,delta_krw,balance_after_krw,created_at)
        VALUES(?,?,?,?,UTC_TIMESTAMP(6))
        """,
        event,
        account.id,
        delta,
        balance);
  }

  private long scalar(String sql, Object... args) {
    return jdbc.queryForObject(sql, Long.class, args);
  }

  private long insert(String sql, long reference) {
    var key = new GeneratedKeyHolder();
    jdbc.update(
        connection -> {
          var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
          statement.setLong(1, reference);
          return statement;
        },
        key);
    return key.getKey().longValue();
  }

  private String manifest(List<InputHour> hours, List<MarketDay> days, Plant plant) {
    var inputs = new LinkedHashMap<String, Object>();
    inputs.put("region", plant.region);
    inputs.put("recWeight", plant.recWeight);
    inputs.put("monthlyCostKrw", plant.monthlyCost);
    inputs.put(
        "hourly",
        hours.stream()
            .map(
                hour ->
                    List.of(
                        hour.hour.toString(),
                        hour.generation,
                        hour.smp,
                        hour.generationSource,
                        hour.smpSource))
            .toList());
    inputs.put(
        "rec",
        days.stream()
            .map(
                day ->
                    List.of(
                        day.day.toString(),
                        day.price == null ? BigDecimal.ZERO : day.price,
                        day.volume,
                        day.source))
            .toList());
    try {
      return json.writeValueAsString(inputs);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Cannot preserve settlement inputs", exception);
    }
  }
}

package com.sunnytech.batch.settlement;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.metrics.IMetricsTracker;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionListener;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "settlement.run.enabled", havingValue = "true")
class SettlementJobConfiguration {
  // The synchronous launcher creates SERIALIZABLE job metadata before invoking beforeJob.
  // Serialize just that interval, leaving independent plants' steps free to overlap.
  private final java.util.concurrent.locks.ReentrantLock creation =
      new java.util.concurrent.locks.ReentrantLock(true);

  private void releaseCreationLock() {
    if (creation.isHeldByCurrentThread()) {
      creation.unlock();
    }
  }

  private static final Logger LOG = LoggerFactory.getLogger(SettlementJobConfiguration.class);
  private static final Logger EVENTS = LoggerFactory.getLogger("sunnytech.settlement.events");

  private enum Outcome {
    COMPLETED,
    NO_DIVIDEND,
    WAITING_INPUTS,
    START_FAILED,
    RECONCILIATION_FAILED,
    EXECUTION_FAILED,
    ERROR
  }

  private static final String NO_DIVIDEND = "NO_DIVIDEND";

  @Bean
  Job monthlySettlementJob(
      JobRepository jobs, PlatformTransactionManager transactions, SettlementWorker worker) {
    var snapshot =
        new StepBuilder("freezeMonthlySettlement", jobs)
            .tasklet(
                (contribution, context) -> {
                  boolean payable =
                      worker.prepare(
                          contribution
                              .getStepExecution()
                              .getJobParameters()
                              .getLong("settlementId"));
                  if (!payable) {
                    contribution.setExitStatus(new ExitStatus(NO_DIVIDEND));
                  }
                  return RepeatStatus.FINISHED;
                },
                transactions)
            .build();
    var payout =
        new StepBuilder("payMonthlySettlement", jobs)
            .tasklet(
                (contribution, context) -> {
                  worker.pay(
                      contribution.getStepExecution().getJobParameters().getLong("settlementId"));
                  return RepeatStatus.FINISHED;
                },
                transactions)
            .build();
    return new JobBuilder("monthlySettlement", jobs)
        .listener(
            new JobExecutionListener() {
              @Override
              public void beforeJob(JobExecution execution) {
                releaseCreationLock();
                worker.recordExecution(
                    execution.getJobParameters().getLong("runId"), execution.getId());
              }
            })
        .start(snapshot)
        .on(NO_DIVIDEND)
        .end()
        .from(snapshot)
        .on(ExitStatus.COMPLETED.getExitCode())
        .to(payout)
        .from(snapshot)
        .on("*")
        .fail()
        .end()
        .build();
  }

  @Bean
  ApplicationRunner settlementQueueRunner(
      JobLauncher launcher,
      Job monthlySettlementJob,
      SettlementWorker worker,
      DataSource source,
      @Value("${settlement.run.parallelism:1}") int parallelism,
      @Value("${settlement.run.measure-pool:false}") boolean measurePool) {
    if (parallelism != 1 && parallelism != 2 && parallelism != 4) {
      throw new IllegalArgumentException("settlement.run.parallelism must be 1, 2 or 4");
    }
    // Each tasklet holds a connection while its payment transaction acquires another.
    if (parallelism > 1
        && source instanceof HikariDataSource pool
        && pool.getMaximumPoolSize() > 0
        && pool.getMaximumPoolSize() <= parallelism) {
      throw new IllegalArgumentException("Hikari pool size must exceed settlement parallelism");
    }
    var stats = new PoolStats();
    if (measurePool) {
      if (!(source instanceof HikariDataSource pool)) {
        throw new IllegalArgumentException("Pool measurement requires HikariCP");
      }
      pool.setMetricsTrackerFactory((name, poolStats) -> stats);
    }
    return args -> {
      if (args.containsOption("settlement.run.recover-interrupted-id")) {
        if (!List.of("true").equals(args.getOptionValues("settlement.run.worker-stopped"))
            || args.containsOption("settlement.run.recover-id")) {
          throw new IllegalArgumentException(
              "Confirm the original worker is stopped and specify only one recovery mode");
        }
        long runId = recoveryId(args.getOptionValues("settlement.run.recover-interrupted-id"));
        if (!worker.recoverInterruptedRun(runId)) {
          throw new IllegalStateException(
              "Settlement run is not eligible for interrupted recovery");
        }
        return;
      }
      if (args.containsOption("settlement.run.recover-id")) {
        long runId = recoveryId(args.getOptionValues("settlement.run.recover-id"));
        if (!worker.requeueUnlaunchedRun(runId)) {
          throw new IllegalStateException("Settlement run is not eligible for pre-launch recovery");
        }
      }
      try {
        dispatch(
            worker.queued(),
            parallelism,
            run -> launch(run, launcher, monthlySettlementJob, worker));
      } finally {
        if (measurePool) {
          LOG.info(
              "SETTLEMENT_POOL acquisitions={} acquire_ns={} max_ns={} timeouts={}",
              stats.count.sum(),
              stats.elapsed.sum(),
              stats.max.get(),
              stats.timeouts.sum());
        }
      }
    };
  }

  private void launch(
      SettlementWorker.Run run,
      JobLauncher launcher,
      Job monthlySettlementJob,
      SettlementWorker worker) {
    if (!worker.claim(run)) {
      return;
    }
    long start = System.nanoTime();
    Outcome outcome = Outcome.ERROR;
    try {
      JobExecution execution;
      creation.lock();
      try {
        execution =
            launcher.run(
                monthlySettlementJob,
                new JobParametersBuilder()
                    .addLong("plantId", run.plant())
                    .addString("settlementMonth", run.month().toString().substring(0, 7))
                    .addLong("settlementId", run.settlement(), false)
                    .addLong("runId", run.id(), false)
                    .toJobParameters());
      } catch (org.springframework.batch.core.JobExecutionException | RuntimeException failure) {
        LOG.error(
            "Settlement launch failed for run {} ({})",
            run.id(),
            failure.getClass().getSimpleName());
        worker.fail(run, "BATCH_START_FAILED");
        outcome = Outcome.START_FAILED;
        return;
      } finally {
        releaseCreationLock();
      }
      if (execution.getStatus() == BatchStatus.COMPLETED) {
        worker.complete(run);
        outcome =
            execution.getStepExecutions().stream()
                    .anyMatch(step -> NO_DIVIDEND.equals(step.getExitStatus().getExitCode()))
                ? Outcome.NO_DIVIDEND
                : Outcome.COMPLETED;
      } else {
        var missing =
            execution.getAllFailureExceptions().stream()
                .filter(SettlementInputsMissingException.class::isInstance)
                .map(SettlementInputsMissingException.class::cast)
                .findFirst();
        if (missing.isPresent()) {
          worker.waitForInputs(run, missing.get().sources());
          outcome = Outcome.WAITING_INPUTS;
          return;
        }
        boolean reconciliation =
            execution.getAllFailureExceptions().stream()
                .anyMatch(SettlementReconciliationException::matches);
        worker.fail(run, reconciliation ? "RECONCILIATION_FAILED" : "BATCH_EXECUTION_FAILED");
        outcome = reconciliation ? Outcome.RECONCILIATION_FAILED : Outcome.EXECUTION_FAILED;
      }
    } finally {
      if (EVENTS.isDebugEnabled()) {
        String id = java.util.UUID.randomUUID().toString().replace("-", "");
        EVENTS.debug(
            """
{"event_id":"{}","trace_id":"{}","operation":"SETTLEMENT","outcome":"{}","duration_ms":{}}""",
            id,
            id,
            outcome,
            java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
      }
    }
  }

  static void dispatch(
      List<SettlementWorker.Run> queue, int parallelism, Consumer<SettlementWorker.Run> launch) {
    if (parallelism == 1 || queue.size() < 2) {
      queue.forEach(launch);
      return;
    }
    var partitions =
        queue.stream()
            .collect(
                Collectors.groupingBy(
                    SettlementWorker.Run::plant, LinkedHashMap::new, Collectors.toList()));
    var pool = Executors.newFixedThreadPool(Math.min(parallelism, partitions.size()));
    try {
      var tasks =
          partitions.values().stream()
              .map(runs -> CompletableFuture.runAsync(() -> runs.forEach(launch), pool))
              .toArray(CompletableFuture[]::new);
      CompletableFuture.allOf(tasks).join();
    } finally {
      pool.shutdown();
    }
  }

  private static final class PoolStats implements IMetricsTracker {
    final LongAdder count = new LongAdder();
    final LongAdder elapsed = new LongAdder();
    final LongAccumulator max = new LongAccumulator(Long::max, 0);
    final LongAdder timeouts = new LongAdder();

    @Override
    public void recordConnectionAcquiredNanos(long nanos) {
      count.increment();
      elapsed.add(nanos);
      max.accumulate(nanos);
    }

    @Override
    public void recordConnectionTimeout() {
      timeouts.increment();
    }
  }

  private static long recoveryId(List<String> values) {
    if (values.size() != 1) {
      throw new IllegalArgumentException("Specify exactly one settlement recovery run ID");
    }
    long runId = Long.parseLong(values.get(0));
    if (runId <= 0) {
      throw new IllegalArgumentException("Settlement recovery run ID must be positive");
    }
    return runId;
  }
}

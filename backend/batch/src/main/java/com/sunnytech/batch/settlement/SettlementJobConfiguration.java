package com.sunnytech.batch.settlement;

import java.util.List;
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
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "settlement.run.enabled", havingValue = "true")
class SettlementJobConfiguration {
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
      JobLauncher launcher, Job monthlySettlementJob, SettlementWorker worker) {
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
      for (var run : worker.queued()) {
        if (!worker.claim(run)) {
          continue;
        }
        long start = System.nanoTime();
        Outcome outcome = Outcome.ERROR;
        try {
          JobExecution execution;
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
          } catch (org.springframework.batch.core.JobExecutionException
              | RuntimeException failure) {
            LOG.error(
                "Settlement launch failed for run {} ({})",
                run.id(),
                failure.getClass().getSimpleName());
            worker.fail(run, "BATCH_START_FAILED");
            outcome = Outcome.START_FAILED;
            continue;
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
              continue;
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
    };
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

package com.sunnytech.api.generation.schedule;

import com.sunnytech.api.generation.schedule.repository.GenerationRefreshRepository;
import com.sunnytech.api.generation.schedule.repository.GenerationRefreshRepository.Month;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@EnableScheduling
@ConditionalOnProperty(
    name = "generation.rollup.refresh-enabled",
    havingValue = "true",
    matchIfMissing = true)
class GenerationRefresh {
  private static final Logger LOG = LoggerFactory.getLogger(GenerationRefresh.class);
  private final GenerationRefreshRepository repository;
  private final TransactionTemplate transaction;
  private final int batchSize;
  private final Timer success;
  private final Timer failureTimer;

  GenerationRefresh(
      GenerationRefreshRepository repository,
      PlatformTransactionManager manager,
      MeterRegistry metrics,
      @Value("${generation.rollup.batch-size:32}") int batchSize) {
    if (batchSize < 1) {
      throw new IllegalArgumentException("generation.rollup.batch-size must be positive");
    }
    this.repository = repository;
    success = metrics.timer("generation.rollup.refresh", "outcome", "success");
    failureTimer = metrics.timer("generation.rollup.refresh", "outcome", "failure");
    this.batchSize = batchSize;
    transaction = new TransactionTemplate(manager);
    // Nonlocking INSERT ... SELECT avoids an inversion with writers holding hourly rows.
    transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
  }

  @Scheduled(fixedDelayString = "${generation.rollup.delay-ms:30000}")
  void refresh() {
    int completed = 0;
    for (; completed < batchSize; completed++) {
      var current = new AtomicReference<Month>();
      var sample = Timer.start();
      try {
        transaction.executeWithoutResult(
            tx -> {
              current.set(repository.lockNext());
              if (current.get() != null) {
                repository.refresh(current.get());
              }
            });
      } catch (RuntimeException failure) {
        sample.stop(failureTimer);
        LOG.warn(
            "Generation refresh failed for {} ({})",
            current.get(),
            failure.getClass().getSimpleName());
        // Rollback keeps the dirty marker. Move this month behind other waiting work.
        if (current.get() != null) {
          repository.defer(current.get());
        }
        return;
      }
      if (current.get() == null) {
        break;
      }
      sample.stop(success);
    }
    if (completed > 0) {
      LOG.info("Refreshed {} generation months", completed);
    }
  }
}

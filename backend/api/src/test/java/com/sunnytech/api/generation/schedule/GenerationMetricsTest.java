package com.sunnytech.api.generation.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.sunnytech.api.generation.schedule.repository.GenerationRefreshRepository;
import com.sunnytech.api.generation.schedule.repository.GenerationRefreshRepository.Month;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class GenerationMetricsTest {
  @Test
  void countsOnlyCommittedMonthsAndSeparatesFailuresFromIdlePolls() {
    var metrics = new SimpleMeterRegistry();
    var repository = mock(GenerationRefreshRepository.class);
    var tx = mock(PlatformTransactionManager.class);
    when(tx.getTransaction(any())).thenAnswer(i -> new SimpleTransactionStatus());
    var month = new Month(1, LocalDate.of(2025, 1, 1));
    when(repository.pending()).thenReturn(2L);
    when(repository.lockNext()).thenReturn(month).thenReturn(null).thenReturn(month);
    doNothing().doThrow(new IllegalStateException()).when(repository).refresh(month);
    new GenerationQueueMetrics(metrics, repository);
    var worker = new GenerationRefresh(repository, tx, metrics, 32);
    worker.refresh();
    worker.refresh();
    verify(repository).defer(month);
    assertThat(metrics.get("generation.rollup.pending").gauge().value()).isEqualTo(2);
    for (String outcome : new String[] {"success", "failure"}) {
      assertThat(metrics.get("generation.rollup.refresh").tag("outcome", outcome).timer().count())
          .isEqualTo(1);
    }
  }
}

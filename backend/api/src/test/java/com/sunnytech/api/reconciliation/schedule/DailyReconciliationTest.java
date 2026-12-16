package com.sunnytech.api.reconciliation.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sunnytech.api.reconciliation.dto.ReconciliationResponse;
import com.sunnytech.api.reconciliation.service.ReconciliationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

@ExtendWith(OutputCaptureExtension.class)
class DailyReconciliationTest {
  private final ApplicationContextRunner context =
      new ApplicationContextRunner().withUserConfiguration(DailyReconciliation.class);

  @Test
  void disabledByDefault() {
    context.run(ctx -> assertThat(ctx).doesNotHaveBean(DailyReconciliation.class));
  }

  @Test
  void registersOneTaskWhenEnabled() {
    context
        .withPropertyValues("sunnytech.reconciliation.enabled=true")
        .withBean(ReconciliationService.class, () -> mock(ReconciliationService.class))
        .run(
            ctx -> {
              var scheduler = ctx.getBean(ScheduledAnnotationBeanPostProcessor.class);
              assertThat(scheduler.getScheduledTasks()).hasSize(1);
            });
  }

  @Test
  void checksAllLedgersAndOmitsSensitiveExceptionDetails(CapturedOutput output) {
    var service = mock(ReconciliationService.class);
    when(service.read(null, null))
        .thenReturn(new ReconciliationResponse("PASS", null, null))
        .thenReturn(new ReconciliationResponse("FAIL", null, null))
        .thenThrow(new IllegalStateException("sensitive-query"));
    var task = new DailyReconciliation(service);

    task.checkLedger();
    task.checkLedger();
    task.checkLedger();

    verify(service, times(3)).read(null, null);
    assertThat(output.getAll())
        .contains(
            "Daily reconciliation PASS", "Daily reconciliation FAIL", "Daily reconciliation ERROR")
        .doesNotContain("sensitive-query");
  }
}

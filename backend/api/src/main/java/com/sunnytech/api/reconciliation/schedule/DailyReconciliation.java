package com.sunnytech.api.reconciliation.schedule;

import com.sunnytech.api.reconciliation.service.ReconciliationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "sunnytech.reconciliation.enabled", havingValue = "true")
class DailyReconciliation {
  private static final Logger LOG = LoggerFactory.getLogger(DailyReconciliation.class);
  private final ReconciliationService service;

  DailyReconciliation(ReconciliationService service) {
    this.service = service;
  }

  @Scheduled(cron = "0 0 3 * * *", zone = "Asia/Seoul")
  void checkLedger() {
    try {
      if ("PASS".equals(service.read(null, null).status())) {
        LOG.info("Daily reconciliation PASS");
      } else {
        LOG.error("Daily reconciliation FAIL");
      }
    } catch (RuntimeException failure) {
      LOG.error("Daily reconciliation ERROR ({})", failure.getClass().getSimpleName());
    }
  }
}

package com.sunnytech.api.valuation.schedule;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.time.KoreanTime;
import com.sunnytech.api.valuation.repository.ValuationMapper;
import com.sunnytech.api.valuation.service.ValuationService;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "sunnytech.valuation.enabled", havingValue = "true")
public class PriceRefresh {
  private static final Logger LOG = LoggerFactory.getLogger(PriceRefresh.class);
  private final ValuationMapper mapper;
  private final ValuationService service;
  private final Clock clock;

  public PriceRefresh(ValuationMapper mapper, ValuationService service, Clock clock) {
    this.mapper = mapper;
    this.service = service;
    this.clock = clock;
  }

  @Scheduled(initialDelay = 0)
  @Scheduled(cron = "0 */5 * * * *", zone = "Asia/Seoul")
  public void refresh() {
    var instant = clock.instant();
    var now = LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    var today = instant.atZone(KoreanTime.ZONE).toLocalDate();
    var midnight = today.atStartOfDay(KoreanTime.ZONE);
    var start = midnight.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    for (long id : mapper.duePlantIds(now, now.plusHours(1), start, start.plusDays(1), today)) {
      try {
        service.value(id);
        LOG.info("Price refresh completed plantId={}", id);
      } catch (RuntimeException failure) {
        LOG.error(
            "Price refresh failed plantId={} reason={}",
            id,
            failure instanceof BusinessException business
                ? business.errorCode()
                : failure.getClass().getSimpleName());
      }
    }
  }
}

package com.sunnytech.api.generation.schedule;

import com.sunnytech.api.generation.schedule.repository.GenerationRefreshRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile({"perf", "monitoring"})
class GenerationQueueMetrics {
  GenerationQueueMetrics(MeterRegistry metrics, GenerationRefreshRepository repository) {
    metrics.gauge("generation.rollup.pending", repository, GenerationRefreshRepository::pending);
  }
}

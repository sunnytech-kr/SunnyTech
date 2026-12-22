package com.sunnytech.api.generation.repository;

import com.sunnytech.api.generation.GenerationGranularity;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

@Repository
public class GenerationRepository {
  private final GenerationMapper mapper;
  private final boolean readRollups;
  private final MeterRegistry metrics;

  GenerationRepository(
      GenerationMapper mapper,
      MeterRegistry metrics,
      @Value("${generation.rollup.read-enabled:true}") boolean readRollups) {
    this.mapper = mapper;
    this.metrics = metrics;
    for (var granularity : List.of(GenerationGranularity.DAILY, GenerationGranularity.MONTHLY)) {
      reads(granularity, "raw");
      reads(granularity, "rollup");
    }
    this.readRollups = readRollups;
  }

  public record Bucket(LocalDateTime latest, long hours, BigDecimal kwh) {}

  private Counter reads(GenerationGranularity granularity, String source) {
    return metrics.counter(
        "generation.rollup.reads", "granularity", granularity.name(), "source", source);
  }

  public boolean plantExists(long plantId) {
    return mapper.plantExists(plantId);
  }

  public List<Bucket> findBuckets(
      long plantId, LocalDateTime start, LocalDateTime end, GenerationGranularity granularity) {
    boolean eligible =
        granularity == GenerationGranularity.DAILY || granularity == GenerationGranularity.MONTHLY;
    if (readRollups
        && eligible
        && !mapper.hasDirtyMonth(
            plantId, start.toLocalDate().withDayOfMonth(1), end.toLocalDate())) {
      boolean monthly = granularity == GenerationGranularity.MONTHLY;
      reads(granularity, "rollup").increment();
      boolean wholeMonths = start.getDayOfMonth() == 1 && end.getDayOfMonth() == 1;
      return mapper.findRollups(
          plantId, start.toLocalDate(), end.toLocalDate(), monthly, wholeMonths);
    }
    if (eligible) reads(granularity, "raw").increment();
    return mapper.findBuckets(plantId, start, end, granularity);
  }
}

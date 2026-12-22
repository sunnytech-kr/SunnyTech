package com.sunnytech.api.generation.repository;

import com.sunnytech.api.generation.GenerationGranularity;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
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
      reads(granularity, "mixed");
    }
    this.readRollups = readRollups;
  }

  public record Bucket(LocalDateTime latest, long hours, BigDecimal kwh) {}

  public record Range(LocalDateTime start, LocalDateTime end) {}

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
    if (!readRollups || !eligible) {
      if (eligible) reads(granularity, "raw").increment();
      return mapper.findBuckets(plantId, List.of(new Range(start, end)), granularity);
    }

    // Split only on month boundaries so the two queries cannot return the same bucket.
    List<LocalDate> dirty =
        mapper.findDirtyMonths(plantId, start.toLocalDate().withDayOfMonth(1), end.toLocalDate());
    List<Range> clean = new ArrayList<>();
    List<Range> raw = new ArrayList<>();
    LocalDateTime cursor = start;
    for (LocalDate month : dirty) {
      var boundary = month.atStartOfDay();
      if (cursor.isBefore(boundary)) {
        clean.add(new Range(cursor, boundary));
        cursor = boundary;
      } else if (!raw.isEmpty()) {
        // Coalesce adjacent dirty months into a single index range.
        cursor = raw.remove(raw.size() - 1).start();
      }
      var next = boundary.plusMonths(1);
      var limit = next.isAfter(end) ? end : next;
      raw.add(new Range(cursor, limit));
      cursor = limit;
    }
    if (cursor.isBefore(end)) clean.add(new Range(cursor, end));

    if (clean.isEmpty()) {
      reads(granularity, "raw").increment();
      return mapper.findBuckets(plantId, raw, granularity);
    }
    boolean monthly = granularity == GenerationGranularity.MONTHLY;
    boolean wholeMonths = start.getDayOfMonth() == 1 && end.getDayOfMonth() == 1;
    reads(granularity, raw.isEmpty() ? "rollup" : "mixed").increment();
    var rollups = mapper.findRollups(plantId, clean, monthly, wholeMonths);
    if (raw.isEmpty()) return rollups;
    var buckets = new ArrayList<>(rollups);
    buckets.addAll(mapper.findBuckets(plantId, raw, granularity));
    return buckets;
  }
}

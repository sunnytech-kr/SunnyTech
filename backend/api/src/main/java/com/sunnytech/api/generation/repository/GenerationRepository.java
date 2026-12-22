package com.sunnytech.api.generation.repository;

import com.sunnytech.api.generation.GenerationGranularity;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

@Repository
public class GenerationRepository {
  private final GenerationMapper mapper;
  private final boolean readRollups;

  GenerationRepository(
      GenerationMapper mapper,
      @Value("${generation.rollup.read-enabled:true}") boolean readRollups) {
    this.mapper = mapper;
    this.readRollups = readRollups;
  }

  public record Bucket(LocalDateTime latest, long hours, BigDecimal kwh) {}

  public boolean plantExists(long plantId) {
    return mapper.plantExists(plantId);
  }

  public List<Bucket> findBuckets(
      long plantId, LocalDateTime start, LocalDateTime end, GenerationGranularity granularity) {
    if (readRollups
        && (granularity == GenerationGranularity.DAILY
            || granularity == GenerationGranularity.MONTHLY)
        && !mapper.hasDirtyMonth(
            plantId, start.toLocalDate().withDayOfMonth(1), end.toLocalDate())) {
      boolean monthly = granularity == GenerationGranularity.MONTHLY;
      boolean wholeMonths = start.getDayOfMonth() == 1 && end.getDayOfMonth() == 1;
      return mapper.findRollups(
          plantId, start.toLocalDate(), end.toLocalDate(), monthly, wholeMonths);
    }
    return mapper.findBuckets(plantId, start, end, granularity);
  }
}

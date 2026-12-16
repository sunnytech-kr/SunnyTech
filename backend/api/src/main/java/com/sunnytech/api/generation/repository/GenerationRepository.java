package com.sunnytech.api.generation.repository;

import com.sunnytech.api.generation.GenerationGranularity;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

@Repository
public class GenerationRepository {
  private final GenerationMapper mapper;

  GenerationRepository(GenerationMapper mapper) {
    this.mapper = mapper;
  }

  public record Bucket(LocalDateTime latest, long hours, BigDecimal kwh) {}

  public boolean plantExists(long plantId) {
    return mapper.plantExists(plantId);
  }

  public List<Bucket> findBuckets(
      long plantId, LocalDateTime start, LocalDateTime end, GenerationGranularity granularity) {
    return mapper.findBuckets(plantId, start, end, granularity);
  }
}

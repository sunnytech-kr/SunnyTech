package com.sunnytech.api.generation.service;

import com.sunnytech.api.generation.GenerationGranularity;
import com.sunnytech.api.generation.dto.GenerationResponse;
import com.sunnytech.api.generation.repository.GenerationRepository;
import com.sunnytech.api.generation.repository.GenerationRepository.Bucket;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.global.validation.QueryPeriodValidator;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GenerationService {
  private final GenerationRepository repository;

  GenerationService(GenerationRepository repository) {
    this.repository = repository;
  }

  // Dirty markers and buckets must be read from the same committed snapshot.
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public GenerationResponse read(
      long plantId, LocalDate from, LocalDate to, GenerationGranularity granularity) {
    if (plantId <= 0) throw new BusinessException(ErrorCode.INVALID_PERIOD);
    QueryPeriodValidator.validateDates(from, to);
    if (to.isAfter(granularity.maxEndDate(from))) {
      throw new BusinessException(ErrorCode.INVALID_PERIOD);
    }
    if (!repository.plantExists(plantId)) {
      throw new BusinessException(ErrorCode.PLANT_NOT_FOUND);
    }
    var start = from.atStartOfDay();
    var end = to.atStartOfDay();
    var buckets = repository.findBuckets(plantId, start, end, granularity);
    var byPeriod = new HashMap<String, Bucket>();
    long known = 0;
    BigDecimal total = BigDecimal.ZERO;
    LocalDateTime latest = null;
    for (Bucket bucket : buckets) {
      if (bucket.hours() == 0) continue;
      known += bucket.hours();
      total = total.add(bucket.kwh());
      if (latest == null || latest.isBefore(bucket.latest())) latest = bucket.latest();
      byPeriod.put(granularity.period(bucket.latest()), bucket);
    }
    List<GenerationResponse.Item> items = new ArrayList<>();
    if (granularity != GenerationGranularity.TOTAL) {
      for (var cursor = start; cursor.isBefore(end); ) {
        var next = granularity.next(cursor);
        var period = granularity.period(cursor);
        var bucket = byPeriod.get(period);
        long expected = ChronoUnit.HOURS.between(cursor, next.isBefore(end) ? next : end);
        items.add(
            new GenerationResponse.Item(
                period,
                bucket == null ? null : bucket.kwh(),
                status(bucket == null ? 0 : bucket.hours(), expected)));
        cursor = next;
      }
    }
    return new GenerationResponse(
        plantId,
        from,
        to,
        granularity,
        "kWh",
        "SOURCE",
        status(known, ChronoUnit.HOURS.between(start, end)),
        latest == null ? null : latest.toLocalDate(),
        known == 0 ? null : total,
        items);
  }

  private static String status(long known, long expected) {
    if (known == 0) return "UNAVAILABLE";
    return known == expected ? "COMPLETE" : "PARTIAL";
  }
}

package com.sunnytech.batch;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

record ImportJob(long id, Source source, LocalDate from, LocalDate to, String request) {
  enum Source {
    GENERATION("externalId,hourAt,generationKwh"),
    SMP("marketRegion,hourAt,priceKrwPerKwh"),
    REC("marketRegion,tradeDate,averagePriceKrw,tradeVolume");
    final String header;

    Source(String header) {
      this.header = header;
    }
  }

  record Key(String scope, LocalDateTime time) {}

  record Value(BigDecimal price, Long volume, String status) {
    boolean same(Value other) {
      return status.equals(other.status)
          && Objects.equals(volume, other.volume)
          && (price == null
              ? other.price == null
              : other.price != null && price.compareTo(other.price) == 0);
    }
  }

  static final class Rows {
    private final ImportJob job;
    private final Map<Key, Value> records = new LinkedHashMap<>();

    Rows(ImportJob job) {
      this.job = job;
    }

    Map<Key, Value> validated() {
      if (records.isEmpty()) throw new IllegalArgumentException("Empty input");
      if (job.source() != Source.REC) {
        Map<String, Long> totals =
            records.keySet().stream()
                .collect(
                    java.util.stream.Collectors.groupingBy(
                        Key::scope, java.util.stream.Collectors.counting()));
        long hours = java.time.temporal.ChronoUnit.DAYS.between(job.from(), job.to()) * 24;
        if (totals.values().stream().anyMatch(n -> n != hours))
          throw new IllegalArgumentException("Incomplete hourly series");
      }
      return records;
    }

    void add(String scope, LocalDateTime time, BigDecimal price, Long volume) {
      if (scope.isBlank()
          || time.getMinute() != 0
          || time.getSecond() != 0
          || time.getNano() != 0
          || time.toLocalDate().isBefore(job.from())
          || !time.toLocalDate().isBefore(job.to()))
        throw new IllegalArgumentException("Invalid range");
      switch (job.source()) {
        case GENERATION -> {
          if (!scope.matches("[^:\\s]+:[^:\\s]+") || price != null && price.signum() < 0)
            throw new IllegalArgumentException("Invalid generator");
        }
        case SMP -> {
          if (!Set.of("MAINLAND", "JEJU").contains(scope))
            throw new IllegalArgumentException("Invalid SMP region");
        }
        case REC -> {
          if (!scope.equals("NATIONAL")
              || volume != null && volume < 0
              || price != null && price.signum() < 0)
            throw new IllegalArgumentException("Invalid REC value");
        }
      }
      if (price != null
          && (price.precision() - (long) price.scale() > 15
              || price.scale() > 9 && price.stripTrailingZeros().scale() > 9))
        throw new IllegalArgumentException("Outside DECIMAL(24,9)");
      boolean missing =
          job.source() == Source.REC
              ? volume == null || (volume > 0 && price == null)
              : price == null;
      if (records.size() >= 500000
          || records.putIfAbsent(
                  new Key(scope, time),
                  new Value(price, volume, missing ? "UNAVAILABLE" : "COMPLETE"))
              != null) throw new IllegalArgumentException("Duplicate or oversized input");
    }
  }
}

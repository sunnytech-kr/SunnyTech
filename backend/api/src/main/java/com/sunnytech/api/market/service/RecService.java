package com.sunnytech.api.market.service;

import com.sunnytech.api.generation.GenerationGranularity;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.global.validation.QueryPeriodValidator;
import com.sunnytech.api.market.dto.RecTrend;
import com.sunnytech.api.market.dto.RecTrend.Item;
import com.sunnytech.api.market.repository.RecMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RecService {
  private final RecMapper mapper;

  RecService(RecMapper mapper) {
    this.mapper = mapper;
  }

  @Transactional(readOnly = true)
  public RecTrend read(
      LocalDate from, LocalDate to, String region, GenerationGranularity granularity) {
    QueryPeriodValidator.validateDates(from, to);
    if (!"NATIONAL".equals(region)
        || granularity == GenerationGranularity.HOURLY
        || granularity == GenerationGranularity.TOTAL
        || to.isAfter(granularity.maxEndDate(from)))
      throw new BusinessException(ErrorCode.INVALID_PERIOD);
    var items = new ArrayList<Item>();
    var end = to.atStartOfDay();
    var points = new HashMap<LocalDate, RecMapper.Point>();
    for (var point : mapper.points(from, to)) points.put(point.tradeDate(), point);
    for (var start = from.atStartOfDay(); start.isBefore(end); start = granularity.next(start)) {
      var next = granularity.next(start);
      items.add(
          aggregate(granularity.period(start), start, next.isAfter(end) ? end : next, points));
    }
    return new RecTrend(
        region, "KRW_PER_REC", granularity.name(), "VOLUME_WEIGHTED_MEAN", "SOURCE", items);
  }

  private Item aggregate(
      String period,
      LocalDateTime start,
      LocalDateTime end,
      Map<LocalDate, RecMapper.Point> points) {
    BigDecimal weighted = BigDecimal.ZERO;
    long volume = 0;
    int days = 0;
    boolean nonTrading = false;
    boolean hasZero = false;
    boolean missing = false;
    for (var day = start.toLocalDate(); day.isBefore(end.toLocalDate()); day = day.plusDays(1)) {
      var point = points.get(day);
      if (point == null) continue;
      if ("NON_TRADING".equals(point.dataStatus())) {
        nonTrading = true;
        continue;
      }
      if (!"COMPLETE".equals(point.dataStatus())
          || point.price() == null
          || point.volume() == null
          || point.volume() < 0) {
        missing = true;
        continue;
      }
      if (point.volume() > 0) days++;
      else hasZero = true;
      weighted = weighted.add(point.price().multiply(BigDecimal.valueOf(point.volume())));
      volume = Math.addExact(volume, point.volume());
    }
    if (missing) return new Item(period, null, null, days, "MISSING");
    if (volume == 0) {

      if (hasZero) return new Item(period, null, 0L, 0, "MISSING");
      return new Item(
          period,
          null,
          nonTrading ? Long.valueOf(0) : null,
          0,
          nonTrading ? "NON_TRADING" : "NO_DATA");
    }
    return new Item(
        period,
        weighted.divide(BigDecimal.valueOf(volume), 9, RoundingMode.HALF_UP),
        volume,
        days,
        "COMPLETE");
  }
}

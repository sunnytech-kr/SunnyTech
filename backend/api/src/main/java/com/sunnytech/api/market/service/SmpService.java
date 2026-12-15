package com.sunnytech.api.market.service;

import com.sunnytech.api.generation.GenerationGranularity;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.global.validation.QueryPeriodValidator;
import com.sunnytech.api.market.dto.SmpTrend;
import com.sunnytech.api.market.dto.SmpTrend.Item;
import com.sunnytech.api.market.repository.SmpMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SmpService {
  private final SmpMapper mapper;

  SmpService(SmpMapper mapper) {
    this.mapper = mapper;
  }

  @Transactional(readOnly = true)
  public SmpTrend read(
      LocalDate from, LocalDate to, String region, GenerationGranularity granularity) {
    QueryPeriodValidator.validateDates(from, to);
    if (!Set.of("MAINLAND", "JEJU").contains(region)
        || granularity == GenerationGranularity.TOTAL
        || to.isAfter(granularity.maxEndDate(from)))
      throw new BusinessException(ErrorCode.INVALID_PERIOD);
    var items = new ArrayList<Item>();
    var end = to.atStartOfDay();
    // Historical fixtures use LAND. Prefer canonical MAINLAND when both sources cover an hour.
    var points = new HashMap<LocalDateTime, SmpMapper.Point>();
    for (var point :
        mapper.points(
            region, region.equals("MAINLAND") ? "LAND" : region, from.atStartOfDay(), end)) {
      points.merge(
          point.hourAt(),
          point,
          (oldValue, newValue) -> region.equals(newValue.region()) ? newValue : oldValue);
    }
    for (var start = from.atStartOfDay(); start.isBefore(end); start = granularity.next(start)) {
      var next = granularity.next(start);
      items.add(
          aggregate(granularity.period(start), start, next.isAfter(end) ? end : next, points));
    }
    return new SmpTrend(
        region, "KRW_PER_KWH", granularity.name(), "ARITHMETIC_MEAN", "SOURCE", items);
  }

  private Item aggregate(
      String period,
      LocalDateTime start,
      LocalDateTime end,
      Map<LocalDateTime, SmpMapper.Point> points) {
    BigDecimal sum = BigDecimal.ZERO;
    int count = 0;
    for (var hour = start; hour.isBefore(end); hour = hour.plusHours(1)) {
      var point = points.get(hour);
      if (point == null || !"COMPLETE".equals(point.dataStatus()) || point.price() == null)
        return new Item(period, null, "MISSING");
      sum = sum.add(point.price());
      count++;
    }
    return new Item(
        period, sum.divide(BigDecimal.valueOf(count), 9, RoundingMode.HALF_UP), "COMPLETE");
  }
}

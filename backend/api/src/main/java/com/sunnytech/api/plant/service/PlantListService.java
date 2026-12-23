package com.sunnytech.api.plant.service;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.global.time.KoreanTime;
import com.sunnytech.api.plant.dto.PlantListResponse;
import com.sunnytech.api.plant.repository.PlantListMapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlantListService {
  private final PlantListMapper mapper;

  PlantListService(PlantListMapper mapper) {
    this.mapper = mapper;
  }

  @Transactional(readOnly = true)
  public PlantListResponse list(
      String keyword,
      String region,
      BigDecimal minimum,
      String riskLevel,
      String sortBy,
      String direction,
      int page,
      int size) {
    if (page < 0
        || size < 1
        || size > 100
        || !Set.of("NAME", "PRICE", "DIVIDEND_YIELD").contains(sortBy)
        || !Set.of("ASC", "DESC").contains(direction)
        || (minimum != null && minimum.signum() < 0))
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    long offset = (long) page * size;
    var filter =
        new PlantListMapper.Filter(
            clean(keyword, 255),
            PlantRegion.matches(clean(region, 80)),
            minimum,
            clean(riskLevel, 32),
            sortBy,
            "DESC".equals(direction),
            offset,
            size,
            LocalDateTime.now(ZoneOffset.UTC));
    long count = mapper.count(filter);
    var items =
        mapper.search(filter).stream()
            .map(
                r ->
                    new PlantListResponse.Item(
                        r.plantId(),
                        r.name(),
                        PlantRegion.code(r.region()),
                        r.capacityKw(),
                        r.unitPriceKrw(),
                        r.totalUnits(),
                        r.availableUnits(),
                        r.annualYield(),
                        r.riskLevel(),
                        r.status(),
                        r.dataAsOf() == null
                            ? null
                            : KoreanTime.fromUtc(r.dataAsOf()).toLocalDate()))
            .toList();
    return new PlantListResponse(
        items, page, size, count, (count + size - 1) / size, offset + size < count);
  }

  private static String clean(String value, int max) {
    if (value == null || value.isBlank()) return null;
    if (value.length() > max) throw new BusinessException(ErrorCode.INVALID_REQUEST);
    return value.strip();
  }
}

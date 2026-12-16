package com.sunnytech.api.price.service;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.global.time.KoreanTime;
import com.sunnytech.api.global.validation.QueryPeriodValidator;
import com.sunnytech.api.price.dto.PriceHistory;
import com.sunnytech.api.price.repository.PriceHistoryMapper;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PriceHistoryService {
  private final PriceHistoryMapper mapper;

  PriceHistoryService(PriceHistoryMapper mapper) {
    this.mapper = mapper;
  }

  @Transactional(readOnly = true)
  public PriceHistory read(long id, LocalDate from, LocalDate to) {
    QueryPeriodValidator.validateDates(from, to);
    if (id <= 0 || to.isAfter(from.plusYears(5)))
      throw new BusinessException(ErrorCode.INVALID_PERIOD);
    if (mapper.countPlant(id) == 0) throw new BusinessException(ErrorCode.PLANT_NOT_FOUND);
    var items =
        mapper.versions(id, utcStart(from), utcStart(to)).stream()
            .map(PriceHistoryService::toItem)
            .toList();
    return new PriceHistory(id, "DCF_VALUATION", items);
  }

  private static PriceHistory.Item toItem(PriceHistoryMapper.Version version) {
    return new PriceHistory.Item(
        KoreanTime.fromUtc(version.valuedAt()),
        version.unitPriceKrw(),
        version.priceVersion(),
        KoreanTime.fromUtc(version.effectiveAt()),
        KoreanTime.fromUtc(version.validUntilAt()),
        version.tradingStatus());
  }

  private static LocalDateTime utcStart(LocalDate date) {
    return date.atStartOfDay(KoreanTime.ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
  }
}

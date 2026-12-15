package com.sunnytech.api.portfolio.service;

import com.sunnytech.api.portfolio.dto.HoldingsResponse;
import com.sunnytech.api.portfolio.dto.HoldingsResponse.Item;
import com.sunnytech.api.portfolio.repository.HoldingMapper;
import com.sunnytech.api.portfolio.repository.HoldingMapper.HoldingRow;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HoldingService {
  private static final int DECIMAL_SCALE = 8;
  private static final ZoneId KST = ZoneId.of("Asia/Seoul");
  private final HoldingMapper mapper;

  HoldingService(HoldingMapper mapper) {
    this.mapper = mapper;
  }

  @Transactional(readOnly = true)
  public HoldingsResponse findForMember(long memberId) {
    var holdings = mapper.findByMember(memberId);
    BigDecimal totalValue =
        holdings.stream()
            .map(HoldingService::marketValue)
            .filter(Objects::nonNull)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    return new HoldingsResponse(holdings.stream().map(row -> toItem(row, totalValue)).toList());
  }

  private static Item toItem(HoldingRow row, BigDecimal totalValue) {
    BigDecimal cost = BigDecimal.valueOf(row.acquisitionCostKrw());
    BigDecimal averagePrice = divide(cost, BigDecimal.valueOf(row.quantity()));
    BigDecimal value = marketValue(row);
    BigDecimal pnl = value == null ? null : value.subtract(cost);
    OffsetDateTime validUntil =
        row.priceValidUntilAt() == null
            ? null
            : row.priceValidUntilAt()
                .atOffset(ZoneOffset.UTC)
                .atZoneSameInstant(KST)
                .toOffsetDateTime();
    return new Item(
        row.plantId(),
        row.plantName(),
        row.quantity(),
        averagePrice,
        row.acquisitionCostKrw(),
        row.currentUnitPriceKrw(),
        value,
        pnl,
        percent(pnl, cost),
        percent(value, totalValue),
        row.priceVersion(),
        row.priceExpired(),
        validUntil);
  }

  private static BigDecimal marketValue(HoldingRow row) {
    return row.currentUnitPriceKrw() == null
        ? null
        : BigDecimal.valueOf(row.currentUnitPriceKrw())
            .multiply(BigDecimal.valueOf(row.quantity()));
  }

  private static BigDecimal percent(BigDecimal numerator, BigDecimal denominator) {
    return numerator == null || denominator.signum() == 0
        ? null
        : divide(numerator.movePointRight(2), denominator);
  }

  private static BigDecimal divide(BigDecimal numerator, BigDecimal denominator) {
    return numerator.divide(denominator, DECIMAL_SCALE, RoundingMode.HALF_UP);
  }
}

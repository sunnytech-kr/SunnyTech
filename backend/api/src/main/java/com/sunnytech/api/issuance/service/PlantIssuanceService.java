package com.sunnytech.api.issuance.service;

import com.sunnytech.api.global.GeneratedId;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.issuance.dto.PlantIssuanceResponse;
import com.sunnytech.api.issuance.repository.PlantIssuanceMapper;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlantIssuanceService {
  private static final ZoneOffset KST = ZoneOffset.ofHours(9);

  private final PlantIssuanceMapper issuance;

  PlantIssuanceService(PlantIssuanceMapper issuance) {
    this.issuance = issuance;
  }

  @Transactional
  public PlantIssuanceResponse issue(long plantId) {
    // Keep the eligibility check and all writes under the same plant lock.
    var plant = issuance.lockPlant(plantId);
    if (plant == null) {
      throw new BusinessException(ErrorCode.PLANT_NOT_FOUND);
    }
    if (plant.issuedAt() != null) {
      throw new BusinessException(ErrorCode.ALREADY_ISSUED);
    }
    var valuation = issuance.findValuation(plantId);
    if (valuation == null
        || plant.discountRatePct() == null
        || plant.operationStartDate() == null
        || plant.operationEndDate() == null
        || plant.operationEndDate().isBefore(plant.operationStartDate())) {
      throw new BusinessException(ErrorCode.VALUATION_UNAVAILABLE);
    }
    Long targetPrice = plant.targetPriceKrw();
    Long value = valuation.valueKrw();
    if (targetPrice == null || targetPrice <= 0 || value == null || value < targetPrice) {
      throw new BusinessException(ErrorCode.INVALID_PLANT_VALUE);
    }

    // All inputs are whole won; positive integer division implements the contract's floor.
    long units = value / targetPrice;
    long price = value / units;
    long reserve = price * units / 10;
    var issuedAt = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    var now = issuedAt.toLocalDateTime();

    // Only now is the denominator for the pre-issuance valuation known.
    var months = issuance.forecastMonths(valuation.id());
    if (months.size() == 12) {
      var issued = BigDecimal.valueOf(units);
      long annual =
          months.stream()
              .map(month -> month.dividend(issued, BigDecimal.ONE))
              .reduce(BigDecimal.ZERO, BigDecimal::add)
              .longValueExact();
      issuance.saveDividend(valuation.id(), annual);
    }

    var trading = new GeneratedId();
    var business = new GeneratedId();
    issuance.insertAccount(trading, plantId, "TRADING", reserve, now);
    issuance.insertAccount(business, plantId, "BUSINESS", 0, now);
    long tradingId = trading.getId();

    issuance.insertHolding(plantId, tradingId, units, now);
    var issueEvent = new GeneratedId();
    issuance.insertIssueEvent(issueEvent, plantId, now);
    issuance.insertUnitEntry(issueEvent.getId(), plantId, tradingId, units, now);

    if (reserve > 0) {
      var fundingEvent = new GeneratedId();
      issuance.insertFundingEvent(fundingEvent, tradingId, now);
      issuance.insertCashEntry(fundingEvent.getId(), tradingId, reserve, now);
    }
    issuance.insertPrice(plantId, valuation.id(), price, now, now.plusHours(24));
    issuance.markIssued(plantId, units, now);

    return new PlantIssuanceResponse(
        plantId,
        value,
        units,
        units,
        price,
        "v1",
        "ACTIVE",
        reserve,
        tradingId,
        business.getId(),
        issuedAt.withOffsetSameInstant(KST));
  }
}

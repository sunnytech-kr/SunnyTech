package com.sunnytech.api.tradingstatus.service;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.tradingstatus.dto.PlantTradingStatusRequest;
import com.sunnytech.api.tradingstatus.dto.PlantTradingStatusResponse;
import com.sunnytech.api.tradingstatus.policy.TradingEligibility;
import com.sunnytech.api.tradingstatus.repository.PlantTradingStatusMapper;
import com.sunnytech.api.tradingstatus.repository.PlantTradingStatusMapper.Plant;
import com.sunnytech.api.tradingstatus.repository.PlantTradingStatusMapper.Price;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlantTradingStatusService {
  private static final ZoneOffset KST = ZoneOffset.ofHours(9);
  private final PlantTradingStatusMapper mapper;
  private final Clock clock;

  PlantTradingStatusService(PlantTradingStatusMapper mapper, Clock clock) {
    this.mapper = mapper;
    this.clock = clock;
  }

  @Transactional
  public PlantTradingStatusResponse change(long plantId, PlantTradingStatusRequest request) {
    if (plantId <= 0
        || request == null
        || !TradingEligibility.supportsTrading(request.status())
        || request.reason() == null) throw new BusinessException(ErrorCode.INVALID_REQUEST);
    String reason = request.reason().strip();
    if (reason.isEmpty() || reason.codePointCount(0, reason.length()) > 255) {
      throw new BusinessException(ErrorCode.INVALID_REQUEST);
    }
    Plant plant = mapper.lockPlant(plantId);
    if (plant == null) throw new BusinessException(ErrorCode.PLANT_NOT_FOUND);
    if (plant.currentVersion() == null || plant.issuedAt() == null) throw conflict();
    Price price = mapper.findPrice(plantId, plant.currentVersion());
    if (price == null) throw conflict();
    String previous =
        TradingEligibility.adminStatus(plant.adminTradingStatus(), price.tradingStatus());
    // This endpoint cannot reopen legacy lifecycle states, even with an ACTIVE override.
    if (!TradingEligibility.supportsTrading(previous)
        || !TradingEligibility.supportsTrading(price.tradingStatus())) throw conflict();
    LocalDateTime now =
        LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    if (request.status().equals(previous)) {
      LocalDateTime updated =
          plant.adminStatusUpdatedAt() != null
              ? plant.adminStatusUpdatedAt()
              : (plant.adminTradingStatus() == null ? plant.issuedAt() : plant.updatedAt());
      // #10 may leave both administrator fields unset. Pin that initial state once so later
      // metadata or price updates cannot change the status timestamp of an identical request.
      if (plant.adminTradingStatus() == null || plant.adminStatusUpdatedAt() == null) {
        if (mapper.initAdminStatus(plantId, previous, updated) != 1) throw conflict();
      }
      return response(plantId, previous, previous, plant, price, updated, now);
    }
    // Price validity controls permission, not whether an administrator can record intent.
    mapper.insertHistory(plantId, plant.currentVersion(), previous, request.status(), reason, now);
    if (mapper.updateAdminStatus(plantId, request.status(), now) != 1) throw conflict();
    return response(plantId, previous, request.status(), plant, price, now, now);
  }

  private static PlantTradingStatusResponse response(
      long id,
      String previous,
      String status,
      Plant plant,
      Price price,
      LocalDateTime updatedAt,
      LocalDateTime now) {
    var permission =
        TradingEligibility.evaluate(
            status,
            price.tradingStatus(),
            price.unitPriceKrw(),
            price.effectiveAt(),
            price.validUntilAt(),
            plant.operationStartDate(),
            plant.operationEndDate(),
            now);
    return new PlantTradingStatusResponse(
        id,
        plant.currentVersion(),
        previous,
        status,
        permission.buyable(),
        permission.redeemable(),
        updatedAt.atOffset(ZoneOffset.UTC).withOffsetSameInstant(KST));
  }

  private static BusinessException conflict() {
    return new BusinessException(ErrorCode.TRADING_SUSPENDED);
  }
}

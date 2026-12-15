package com.sunnytech.api.simulation.service;

import com.sunnytech.api.account.repository.AccountMapper;
import com.sunnytech.api.forecast.service.ForecastService;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.global.time.KoreanTime;
import com.sunnytech.api.plant.repository.PlantDetailRepository;
import com.sunnytech.api.plant.repository.PlantDetailRepository.Detail;
import com.sunnytech.api.simulation.dto.SimulationRequest;
import com.sunnytech.api.simulation.dto.SimulationResponse;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class SimulationService {
  private final PlantDetailRepository plants;
  private final AccountMapper accounts;
  private final ForecastService forecasts;
  private final Clock clock;

  public SimulationService(
      PlantDetailRepository plants,
      AccountMapper accounts,
      ForecastService forecasts,
      Clock clock) {
    this.plants = plants;
    this.accounts = accounts;
    this.forecasts = forecasts;
    this.clock = clock;
  }

  public SimulationResponse simulate(long plantId, SimulationRequest request, Long memberId) {
    var now = OffsetDateTime.now(clock.withZone(KoreanTime.ZONE)).truncatedTo(ChronoUnit.SECONDS);
    var end = now.plusMonths(request.holdingMonths());
    var plant =
        plants.find(plantId).orElseThrow(() -> new BusinessException(ErrorCode.PLANT_NOT_FOUND));
    validate(plant, now, end);
    long unit = plant.unitPriceKrw();
    long quantity =
        request.quantity() == null ? request.investmentAmountKrw() / unit : request.quantity();
    if (quantity == 0) throw new BusinessException(ErrorCode.ZERO_PURCHASE_QUANTITY);
    try {
      long invested = Math.multiplyExact(quantity, unit);
      long requested =
          request.investmentAmountKrw() == null ? invested : request.investmentAmountKrw();
      long sale = Math.multiplyExact(quantity, request.assumedSellPriceKrw());
      long dividend = dividend(plant, quantity, now, end);
      long proceeds = Math.addExact(dividend, sale);
      long total = proceeds - invested;
      BigDecimal pct =
          BigDecimal.valueOf(total)
              .movePointRight(2)
              .divide(BigDecimal.valueOf(invested), 8, RoundingMode.HALF_UP);
      return new SimulationResponse(
          plantId,
          now,
          now,
          unit,
          plant.priceVersion(),
          quantity,
          requested,
          invested,
          requested - invested,
          request.holdingMonths(),
          now,
          end,
          "MONTHLY_FORECAST_TIME_PRORATED",
          request.assumedSellPriceKrw(),
          dividend,
          sale - invested,
          total,
          pct,
          proceeds,
          memberId == null ? null : affordable(memberId, invested),
          plant.availableUnits() != null && plant.availableUnits() >= quantity,
          "FORECAST",
          List.of("예상 배당은 확정 금액과 다를 수 있으며 보유 종료 이후 지급될 수 있습니다."));
    } catch (ArithmeticException ex) {
      throw new BusinessException(ErrorCode.INVALID_INVESTMENT_INPUT);
    }
  }

  private boolean affordable(long memberId, long invested) {
    var account = accounts.findUserAccount(memberId);
    return account != null && account.availableCashKrw() >= invested;
  }

  private static void validate(Detail p, OffsetDateTime start, OffsetDateTime end) {
    if (p.issuedAt() == null
        || KoreanTime.fromUtc(p.issuedAt()).isAfter(start)
        || p.totalUnits() == null
        || p.totalUnits() <= 0
        || p.unitPriceKrw() == null
        || p.unitPriceKrw() <= 0
        || p.effectiveAt() == null
        || KoreanTime.fromUtc(p.effectiveAt()).isAfter(start))
      throw new BusinessException(ErrorCode.PRICE_UNAVAILABLE);
    if (p.validUntilAt() != null && !start.isBefore(KoreanTime.fromUtc(p.validUntilAt())))
      throw new BusinessException(ErrorCode.PRICE_EXPIRED);
    if ((p.operationStartDate() != null && start.toLocalDate().isBefore(p.operationStartDate()))
        || "ENDED".equals(p.operationStatus())
        || "CLOSED".equals(p.operationStatus())
        || p.operationEndDate() != null
            && end.minusSeconds(1).toLocalDate().isAfter(p.operationEndDate()))
      throw new BusinessException(ErrorCode.INVALID_HORIZON);
    if (p.monthlyOperatingCostKrw() == null || p.recWeight() == null)
      throw new BusinessException(ErrorCode.FORECAST_UNAVAILABLE);
  }

  private long dividend(Detail plant, long quantity, OffsetDateTime start, OffsetDateTime end) {
    YearMonth first = YearMonth.from(start);
    int horizon = 1 + (int) ChronoUnit.MONTHS.between(first, YearMonth.from(end.minusSeconds(1)));
    ForecastService.Result result;
    try {
      result = forecasts.forecast(plant.plantId(), start, first, horizon);
    } catch (IllegalArgumentException | IllegalStateException e) {
      throw new BusinessException(ErrorCode.FORECAST_UNAVAILABLE);
    }
    if (result.months().size() != horizon)
      throw new BusinessException(ErrorCode.FORECAST_UNAVAILABLE);
    long total = 0;
    for (int i = 0; i < horizon; i++) {
      var month = first.plusMonths(i);
      var prediction = result.months().get(i);
      if (!month.equals(prediction.month()))
        throw new BusinessException(ErrorCode.FORECAST_UNAVAILABLE);
      var monthStart = month.atDay(1).atStartOfDay().atOffset(start.getOffset());
      var monthEnd = monthStart.plusMonths(1);
      long heldSeconds =
          Duration.between(i == 0 ? start : monthStart, i == horizon - 1 ? end : monthEnd)
              .toSeconds();
      long monthSeconds = Duration.between(monthStart, monthEnd).toSeconds();
      // Convert REC/KWh before applying generation. Round only once per month, after both ratios.
      BigDecimal recPerKwh = prediction.recPrice().multiply(plant.recWeight()).movePointLeft(3);
      BigDecimal income =
          prediction
              .generationKwh()
              .multiply(prediction.smpPrice().add(recPerKwh))
              .subtract(BigDecimal.valueOf(plant.monthlyOperatingCostKrw()))
              .max(BigDecimal.ZERO);
      long payout =
          income
              .multiply(BigDecimal.valueOf(quantity))
              .multiply(BigDecimal.valueOf(heldSeconds))
              .divide(
                  BigDecimal.valueOf(plant.totalUnits()).multiply(BigDecimal.valueOf(monthSeconds)),
                  0,
                  RoundingMode.DOWN)
              .longValueExact();
      total = Math.addExact(total, payout);
    }
    return total;
  }
}

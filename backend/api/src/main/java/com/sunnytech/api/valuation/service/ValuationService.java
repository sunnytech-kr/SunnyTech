package com.sunnytech.api.valuation.service;

import static com.sunnytech.api.global.exception.ErrorCode.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunnytech.api.analysis.service.RiskService;
import com.sunnytech.api.forecast.service.ForecastService;
import com.sunnytech.api.forecast.service.ForecastService.Result;
import com.sunnytech.api.global.GeneratedId;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.time.KoreanTime;
import com.sunnytech.api.valuation.dto.ValuationResponse;
import com.sunnytech.api.valuation.repository.ValuationMapper;
import com.sunnytech.api.valuation.repository.ValuationMapper.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ValuationService {
  private final ForecastService forecasts;
  private final RiskService risks;
  private final ValuationMapper mapper;
  private final Clock clock;
  private final ObjectMapper json;
  private final TransactionTemplate tx;

  ValuationService(
      ForecastService forecasts,
      RiskService risks,
      ValuationMapper mapper,
      Clock clock,
      ObjectMapper json,
      PlatformTransactionManager manager) {
    this.forecasts = forecasts;
    this.risks = risks;
    this.mapper = mapper;
    this.clock = clock;
    this.json = json;
    this.tx = new TransactionTemplate(manager);
  }

  public ValuationResponse value(long id) {
    try {
      var asOf =
          clock.instant().atZone(KoreanTime.ZONE).toOffsetDateTime().truncatedTo(ChronoUnit.MICROS);
      var today = asOf.toLocalDate();
      var plant = mapper.find(id, false);
      if (plant == null) throw new BusinessException(PLANT_NOT_FOUND);
      var saved = existing(id, today);
      if (saved != null) return saved;
      validate(plant, today);
      Result result;
      try {
        result = forecasts.forecast(id, asOf, YearMonth.from(today), 12);
      } catch (IllegalArgumentException e) {
        throw new BusinessException(VALUATION_DATA_INCOMPLETE);
      } catch (IllegalStateException e) {
        throw new BusinessException(FORECAST_UNAVAILABLE);
      }
      var dcf = DiscountedCashFlow.calculate(plant, today, result.months());
      if (dcf.value() <= 0 || plant.issued() != null && dcf.value() < plant.units())
        throw new BusinessException(VALUATION_FAILED);
      String risk = risks.risk(id, asOf, plant.weight(), plant.cost());
      return tx.execute(status -> publish(plant, asOf, result, dcf, risk));
    } catch (PessimisticLockingFailureException e) {
      throw new BusinessException(VALUATION_IN_PROGRESS);
    } catch (ArithmeticException | DataAccessException e) {
      throw new BusinessException(VALUATION_FAILED);
    }
  }

  private static void validate(Plant p, LocalDate date) {
    if (p.rate() == null
        || p.rate().signum() < 0
        || p.weight() == null
        || p.weight().signum() < 0
        || p.cost() == null
        || p.start() == null
        || p.end() == null
        || p.end().isBefore(p.start())
        || p.end().isBefore(date)
        || p.issued() != null
            && (p.units() == null
                || p.units() <= 0
                || p.version() == null
                || !p.version().matches("v[1-9][0-9]*")))
      throw new BusinessException(VALUATION_DATA_INCOMPLETE);
  }

  private ValuationResponse existing(long id, LocalDate day) {
    var start =
        day.atStartOfDay(KoreanTime.ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    var v = mapper.latest(id, start, start.plusDays(1));
    if (v == null) return null;
    return new ValuationResponse(
        v.id(),
        id,
        "SUCCESS",
        v.analysisStatus(),
        v.issued(),
        v.version() != null,
        v.previous(),
        v.price(),
        v.version(),
        v.value(),
        v.rate(),
        v.years(),
        v.dataAsOf(),
        KoreanTime.fromUtc(v.valuedAt()));
  }

  private ValuationResponse publish(
      Plant p, OffsetDateTime asOf, Result result, DiscountedCashFlow dcf, String risk) {
    var locked = mapper.find(p.id(), true);
    if (locked == null) throw new BusinessException(PLANT_NOT_FOUND);
    // A concurrent administrator can finish a valuation while the network call is outstanding.
    var saved = existing(p.id(), asOf.toLocalDate());
    if (saved != null) return saved;
    var now =
        LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    if (!p.equals(locked) || !KoreanTime.fromUtc(now).toLocalDate().equals(asOf.toLocalDate()))
      throw new BusinessException(VALUATION_IN_PROGRESS);
    var assumptions =
        serialize(
            Map.of(
                "discountRatePct",
                p.rate(),
                "monthlyDiscountRate",
                dcf.monthlyRate(),
                "monthlyCostKrw",
                p.cost(),
                "recWeight",
                p.weight(),
                "operationStartDate",
                p.start(),
                "operationEndDate",
                p.end(),
                "cycleMonths",
                12,
                "terminalValueKrw",
                0,
                "proration",
                "ACTIVE_CALENDAR_DAYS"));
    long forecastId = persistForecast(p, asOf, result, assumptions);
    var key = new GeneratedId();
    mapper.insertValuation(
        key,
        new Estimate(
            p.id(),
            forecastId,
            dcf.value(),
            p.rate(),
            dcf.remainingYears(),
            dcf.annualDividend(),
            risk,
            assumptions,
            now));
    Long previous = null, price = null;
    String version = null;
    if (p.issued() != null) {
      var current = mapper.price(p.id(), p.version());
      if (current == null || !current.effectiveAt().isBefore(now))
        throw new BusinessException(VALUATION_DATA_INCOMPLETE);
      previous = current.amount();
      price = dcf.value() / p.units();
      version =
          "v" + new java.math.BigInteger(p.version().substring(1)).add(java.math.BigInteger.ONE);
      var refresh =
          new NewPrice(
              p.id(), key.getId(), version, price, current.status(), now, now.plusHours(24));
      mapper.insertPrice(refresh);
      mapper.activate(refresh);
    }
    return new ValuationResponse(
        key.getId(),
        p.id(),
        "SUCCESS",
        "NOT_REQUESTED",
        locked.issued() != null,
        version != null,
        previous,
        price,
        version,
        dcf.value(),
        p.rate(),
        dcf.remainingYears(),
        result.dataAsOf(),
        KoreanTime.fromUtc(now));
  }

  private long persistForecast(
      Plant plant, OffsetDateTime asOf, Result result, String assumptions) {
    long id = plant.id();
    var key = new GeneratedId();
    var models =
        serialize(
            Map.of(
                "generationModel",
                ForecastService.generationModel(result.modelVersion()),
                "marketPriceModel",
                "RECENT_COMPLETED_MONTHS",
                "marketPriceLookbackMonths",
                3));
    var input =
        serialize(
            Map.of(
                "plantId",
                id,
                "plantUpdatedAt",
                plant.updated(),
                "asOf",
                asOf,
                "forecast",
                result,
                "assumptions",
                assumptions));
    mapper.insertForecast(
        key,
        new Prediction(
            id,
            asOf.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(),
            result.dataAsOf(),
            asOf.toLocalDate().withDayOfMonth(1),
            result.modelVersion(),
            sha256(input),
            input,
            models,
            serialize(result.warnings())));
    for (var m : result.months())
      mapper.insertMonth(
          key.getId(), m.month().atDay(1), m.generationKwh(), m.smpPrice(), m.recPrice());
    return key.getId();
  }

  private String serialize(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new BusinessException(VALUATION_FAILED);
    }
  }

  private static String sha256(String input) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}

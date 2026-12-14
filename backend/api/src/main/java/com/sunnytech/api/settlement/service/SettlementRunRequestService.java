package com.sunnytech.api.settlement.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunnytech.api.global.GeneratedId;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.settlement.dto.SettlementRunResponse;
import com.sunnytech.api.settlement.repository.SettlementRunRequestMapper;
import com.sunnytech.api.settlement.repository.SettlementRunRequestMapper.Plant;
import com.sunnytech.api.settlement.repository.SettlementRunRequestMapper.Run;
import com.sunnytech.api.settlement.repository.SettlementRunRequestMapper.Settlement;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SettlementRunRequestService {
  private static final Logger LOGGER = LoggerFactory.getLogger(SettlementRunRequestService.class);
  private static final Pattern MONTH_FORMAT = Pattern.compile("[0-9]{4}-[0-9]{2}");
  private static final int KST_OFFSET_HOURS = 9;
  private final SettlementRunRequestMapper mapper;
  private final ObjectMapper json;
  private final TransactionTemplate transaction;

  SettlementRunRequestService(
      SettlementRunRequestMapper mapper, ObjectMapper json, PlatformTransactionManager manager) {
    this.mapper = mapper;
    this.json = json;
    this.transaction = new TransactionTemplate(manager);
  }

  public Result request(long plantId, String monthText, long actorId) {
    YearMonth month = parseMonth(monthText);
    try {
      return transaction.execute(status -> requestLocked(plantId, month, actorId));
    } catch (DataAccessException | TransactionException failure) {
      LOGGER.warn(
          "Settlement queue request failed. category={}", failure.getClass().getSimpleName());
      throw new BusinessException(ErrorCode.BATCH_START_FAILED);
    }
  }

  private Result requestLocked(long plantId, YearMonth month, long actorId) {
    Plant plant = mapper.lockPlant(plantId);
    if (plant == null) throw new BusinessException(ErrorCode.PLANT_NOT_FOUND);

    LocalDateTime now = mapper.currentUtcTime();
    LocalDateTime monthStart = month.atDay(1).atStartOfDay().minusHours(KST_OFFSET_HOURS);
    LocalDateTime monthEnd =
        month.plusMonths(1).atDay(1).atStartOfDay().minusHours(KST_OFFSET_HOURS);
    if (now.isBefore(monthEnd)) {
      throw new BusinessException(ErrorCode.SETTLEMENT_MONTH_NOT_CLOSED);
    }
    if (plant.issuedAt() == null || !plant.issuedAt().isBefore(monthEnd)) {
      throw new BusinessException(ErrorCode.PLANT_NOT_ISSUED_FOR_PERIOD);
    }

    // UTC and KST share whole-hour boundaries because their offset is exactly nine hours.
    var issueHour = plant.issuedAt().truncatedTo(ChronoUnit.HOURS);
    var effectiveIssue = plant.issuedAt().equals(issueHour) ? issueHour : issueHour.plusHours(1);
    var periodStart = effectiveIssue.isAfter(monthStart) ? effectiveIssue : monthStart;
    var duration = ChronoUnit.SECONDS.between(periodStart, monthEnd);
    Settlement settlement = mapper.lockSettlement(plantId, month.atDay(1));
    if (settlement == null) {
      var cutoff = mapper.findCutoffSequence(plantId, monthEnd);
      var id = new GeneratedId();
      mapper.insertSettlement(
          id, plantId, month.atDay(1), periodStart, monthEnd, duration, cutoff, now);
      settlement = new Settlement(id.getId(), periodStart, monthEnd, "WAITING_DATA", null);
    }

    Run previous = mapper.latestRun(settlement.id());
    if (previous != null && previous.activeKey() != null) {
      if (!List.of("QUEUED", "PROCESSING").contains(previous.status())
          || needsRecovery(previous, now)) {
        throw new BusinessException(ErrorCode.SETTLEMENT_RECOVERY_REQUIRED);
      }
      return result(true, settlement, plantId, month, previous, settlement.status(), List.of());
    }
    if (List.of("COMPLETED", "NO_DIVIDEND").contains(settlement.status())) {
      return result(false, settlement, plantId, month, previous, settlement.status(), List.of());
    }
    if ("PROCESSING".equals(settlement.status())
        || !List.of("WAITING_DATA", "READY", "FAILED").contains(settlement.status())
        || !restartable(previous)) {
      throw new BusinessException(ErrorCode.SETTLEMENT_RECOVERY_REQUIRED);
    }

    if (settlement.fixedAt() == null) {
      if (duration == 0) {
        mapper.markNoDividend(settlement.id(), periodStart, now);
        return result(false, settlement, plantId, month, previous, "NO_DIVIDEND", List.of());
      }
      if (!settlement.startAt().equals(periodStart)) {
        mapper.updatePeriodStart(settlement.id(), periodStart, duration);
        settlement =
            new Settlement(settlement.id(), periodStart, monthEnd, settlement.status(), null);
      }
      List<String> missing = missingData(plantId, plant, settlement);
      if (!missing.isEmpty()) {
        mapper.waitForData(settlement.id(), encode(missing));
        return result(false, settlement, plantId, month, null, "WAITING_DATA", missing);
      }
    }

    var run = new GeneratedId();
    String activeKey = "SETTLEMENT:" + settlement.id();
    mapper.enqueue(run, actorId, settlement.id(), activeKey, now);
    if (settlement.fixedAt() == null) {
      mapper.markProcessing(settlement.id());
    }
    return result(
        true,
        settlement,
        plantId,
        month,
        new Run(run.getId(), "QUEUED", activeKey, null, null),
        settlement.fixedAt() == null ? "PROCESSING" : settlement.status(),
        List.of());
  }

  private List<String> missingData(long plantId, Plant plant, Settlement settlement) {
    if (plant.region() == null
        || plant.region().isBlank()
        || plant.recWeight() == null
        || plant.monthlyCostKrw() == null
        || plant.recWeight().signum() < 0) {
      return List.of("PLANT_CONFIG");
    }
    var fromHour = settlement.startAt().plusHours(KST_OFFSET_HOURS);
    var toHour = settlement.endAt().plusHours(KST_OFFSET_HOURS);
    var fromDay = fromHour.toLocalDate();
    var toDay = toHour.toLocalDate();
    var coverage = mapper.coverage(plantId, plant.region(), fromHour, toHour, fromDay, toDay);

    long hours = ChronoUnit.HOURS.between(fromHour, toHour);
    long days = ChronoUnit.DAYS.between(fromDay, toDay);
    var missing = new ArrayList<String>(3);
    if (coverage.generationHours() != hours) missing.add("GENERATION");
    if (coverage.smpHours() != hours) missing.add("SMP");
    if (coverage.recDays() != days
        || (coverage.generationKwh().signum() > 0
            && plant.recWeight().signum() > 0
            && coverage.recVolume().signum() == 0)) {
      missing.add("REC");
    }
    return missing;
  }

  private String encode(List<String> missing) {
    try {
      return json.writeValueAsString(missing);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("Cannot encode settlement data sources", failure);
    }
  }

  private static boolean restartable(Run previous) {
    return previous == null || List.of("FAILED", "PARTIAL_FAILED").contains(previous.status());
  }

  private static boolean needsRecovery(Run run, LocalDateTime now) {
    return "PROCESSING".equals(run.status())
        && run.jobExecutionId() == null
        && run.startedAt() != null
        && !run.startedAt().isAfter(now.minusMinutes(5));
  }

  private static YearMonth parseMonth(String monthText) {
    if (!MONTH_FORMAT.matcher(monthText).matches()) {
      throw new BusinessException(ErrorCode.INVALID_SETTLEMENT_MONTH);
    }
    try {
      var month = YearMonth.parse(monthText);
      if (month.getYear() < 1001 || month.getYear() > 9998) {
        throw new BusinessException(ErrorCode.INVALID_SETTLEMENT_MONTH);
      }
      return month;
    } catch (DateTimeException failure) {
      throw new BusinessException(ErrorCode.INVALID_SETTLEMENT_MONTH);
    }
  }

  private static Result result(
      boolean accepted,
      Settlement settlement,
      long plantId,
      YearMonth month,
      Run run,
      String settlementStatus,
      List<String> missing) {
    return new Result(
        accepted,
        new SettlementRunResponse(
            settlement.id(),
            run == null ? null : run.id(),
            plantId,
            month.toString(),
            run == null ? null : run.status(),
            settlementStatus,
            missing));
  }

  public record Result(boolean accepted, SettlementRunResponse body) {}
}

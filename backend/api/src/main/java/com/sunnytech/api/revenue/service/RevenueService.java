package com.sunnytech.api.revenue.service;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import com.sunnytech.api.global.time.KoreanTime;
import com.sunnytech.api.global.validation.QueryPeriodValidator;
import com.sunnytech.api.revenue.dto.RevenueResponse;
import com.sunnytech.api.revenue.repository.RevenueRepository;
import com.sunnytech.api.revenue.repository.RevenueRepository.Energy;
import com.sunnytech.api.revenue.repository.RevenueRepository.Plant;
import com.sunnytech.api.revenue.util.RevenueCalculationUtil;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RevenueService {
  private static final ZoneId KST = ZoneId.of("Asia/Seoul");
  private static final Energy NO_ENERGY = new Energy(0, 0, null, null);
  private final RevenueRepository repository;

  RevenueService(RevenueRepository repository) {
    this.repository = repository;
  }

  @Transactional(readOnly = true)
  public RevenueResponse read(long plantId, YearMonth from, YearMonth to) {
    if (plantId <= 0) throw new BusinessException(ErrorCode.INVALID_PERIOD);
    QueryPeriodValidator.validateMonths(from, to, 60);
    Plant plant =
        repository
            .findPlant(plantId)
            .orElseThrow(() -> new BusinessException(ErrorCode.PLANT_NOT_FOUND));
    LocalDateTime start = from.atDay(1).atStartOfDay();
    LocalDateTime end = to.atDay(1).atStartOfDay();
    LocalDateTime issuedInKst =
        plant.issued() == null ? null : KoreanTime.fromUtc(plant.issued()).toLocalDateTime();

    YearMonth issuanceMonth = issuedInKst == null ? null : YearMonth.from(issuedInKst);

    // Months before issuance remain available for historical reference.
    LocalDateTime issueMonthStart =
        issuanceMonth == null ? start : issuanceMonth.atDay(1).atStartOfDay();

    LocalDateTime eligibleFrom =
        issuedInKst == null ? start : issuedInKst.truncatedTo(ChronoUnit.HOURS);

    if (issuedInKst != null && eligibleFrom.isBefore(issuedInKst))
      eligibleFrom = eligibleFrom.plusHours(1);
      eligibleFrom = eligibleFrom.plusHours(1);
    var energy =
        repository.monthlyEnergy(
            plantId, plant.region(), start, end, issueMonthStart, eligibleFrom);
    var prices = repository.monthlyRec(plant.region(), start, end);
    var items = new ArrayList<RevenueResponse.Item>();
    for (var month = from; month.isBefore(to); month = month.plusMonths(1)) {
      boolean issueMonth = month.equals(issuanceMonth);
      long fullHours = month.lengthOfMonth() * 24L;
      long hours =
          issueMonth
              ? ChronoUnit.HOURS.between(eligibleFrom, month.plusMonths(1).atDay(1).atStartOfDay())
              : fullHours;
      boolean issued = issuanceMonth != null && !month.isBefore(issuanceMonth) && hours > 0;
      items.add(
          RevenueCalculationUtil.calculate(
              month,
              plant,
              hours,
              fullHours,
              issued,
              energy.getOrDefault(month, NO_ENERGY),
              prices.get(month)));
    }
    return new RevenueResponse(plantId, "ESTIMATED", items);
  }
}

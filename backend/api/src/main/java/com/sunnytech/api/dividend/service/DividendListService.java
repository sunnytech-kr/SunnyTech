package com.sunnytech.api.dividend.service;

import com.sunnytech.api.dividend.dto.DividendListResponse;
import com.sunnytech.api.dividend.repository.DividendListMapper;
import com.sunnytech.api.dividend.repository.DividendListMapper.Filter;
import com.sunnytech.api.dividend.repository.DividendListMapper.Row;
import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DividendListService {
  private static final Set<String> STATUSES = Set.of("PENDING", "PAID", "FAILED", "SKIPPED");
  private static final ZoneOffset KST = ZoneOffset.ofHours(9);
  private final DividendListMapper mapper;

  public DividendListService(DividendListMapper mapper) {
    this.mapper = mapper;
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public DividendListResponse find(
      long memberId,
      String plantId,
      String fromMonth,
      String toMonth,
      String status,
      String pageText,
      String sizeText) {
    LocalDate from = parseMonth(fromMonth);
    LocalDate to = parseMonth(toMonth);
    if (from != null && to != null && !from.isBefore(to)) throw invalid();
    if (status != null && !STATUSES.contains(status)) throw invalid();
    Long plant = plantId == null ? null : number(plantId, 1, DividendResponseInteger.MAX);
    int page = pageText == null ? 0 : (int) number(pageText, 0, Integer.MAX_VALUE);
    int size = sizeText == null ? 20 : (int) number(sizeText, 1, 100);
    var filter = new Filter(memberId, plant, from, to, status);
    long count = DividendResponseInteger.value(mapper.count(filter));
    long offset = (long) page * size;
    List<DividendListResponse.Item> items =
        offset >= count
            ? List.of()
            : mapper.findPage(filter, offset, size).stream()
                .map(DividendListService::toItem)
                .toList();
    long totalPages = count == 0 ? 0 : 1 + (count - 1) / size;
    var monthlyTotals =
        mapper.monthlyTotals(filter).stream()
            .map(
                row ->
                    new DividendListResponse.MonthlyTotal(
                        YearMonth.of(row.paidYear(), row.paidMonth()),
                        DividendResponseInteger.value(row.paidAmountKrw()),
                        DividendResponseInteger.value(row.paymentCount())))
            .toList();
    return new DividendListResponse(
        items, page, size, count, totalPages, page + 1L < totalPages, monthlyTotals);
  }

  private static LocalDate parseMonth(String value) {
    if (value == null) return null;
    if (!value.matches("[0-9]{4}-[0-9]{2}") || value.startsWith("0000")) throw invalid();
    try {
      return YearMonth.parse(value).atDay(1);
    } catch (DateTimeParseException ex) {
      throw invalid();
    }
  }

  private static long number(String value, long min, long max) {
    if (!value.matches("[0-9]+")) throw invalid();
    try {
      long number = Long.parseLong(value);
      if (number < min || number > max) throw invalid();
      return number;
    } catch (NumberFormatException ex) {
      throw invalid();
    }
  }

  private static BusinessException invalid() {
    return new BusinessException(ErrorCode.INVALID_PERIOD);
  }

  private static DividendListResponse.Item toItem(Row r) {
    return new DividendListResponse.Item(
        DividendResponseInteger.id(r.dividendId()),
        DividendResponseInteger.id(r.plantId()),
        r.plantName(),
        YearMonth.from(r.settlementMonth()),
        DividendResponseInteger.value(r.scheduledAmountKrw()),
        DividendResponseInteger.optional(r.paidAmountKrw()),
        r.status(),
        atKst(r.paidAt()),
        DividendResponseInteger.value(r.holdingUnitSeconds()),
        atKst(r.periodStartAt()),
        atKst(r.periodEndAt()));
  }

  private static OffsetDateTime atKst(LocalDateTime utc) {
    return utc == null ? null : utc.atOffset(ZoneOffset.UTC).withOffsetSameInstant(KST);
  }
}

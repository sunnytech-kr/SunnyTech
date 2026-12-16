package com.sunnytech.api.global.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.global.exception.ErrorCode;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class HistoryQueryTest {
  @Test
  void defaultsToUnboundedPeriodAndFirstPage() {
    var query = HistoryQuery.parse(null, null, null, null);
    assertThat(query.fromUtc()).isNull();
    assertThat(query.toUtc()).isNull();
    assertThat(query.offset()).isZero();
    assertThat(query.result(List.of(), 0))
        .isEqualTo(new PageResponse<>(List.of(), 0, 20, 0, 0, false));
  }

  @Test
  void treatsEachBoundAsMidnightInKoreaAndRestoresTimestampPrecision() {
    var from = HistoryQuery.parse("2024-02-29", null, null, null);
    var to = HistoryQuery.parse(null, "2024-03-01", null, null);
    assertThat(from.fromUtc()).isEqualTo(LocalDateTime.parse("2024-02-28T15:00:00"));
    assertThat(to.toUtc()).isEqualTo(LocalDateTime.parse("2024-02-29T15:00:00"));
    assertThat(HistoryQuery.inKst(to.toUtc().minusNanos(1000)))
        .isEqualTo(OffsetDateTime.parse("2024-02-29T23:59:59.999999+09:00"));
  }

  @ParameterizedTest
  @CsvSource({
    "2026-12-01,2026-12-01",
    "2026-12-02,2026-12-01",
    "2026-02-29,",
    "2026-2-01,",
    ",2026-02-01T00:00:00",
    "'',"
  })
  void rejectsInvalidPeriod(String from, String to) {
    var error =
        assertThrows(BusinessException.class, () -> HistoryQuery.parse(from, to, null, null));
    assertThat(error.errorCode()).isEqualTo(ErrorCode.INVALID_PERIOD);
  }

  @ParameterizedTest
  @CsvSource({"-1,", "2147483648,", "'',", "1.0,", ",0", ",101", ",''", ",-1", ",abc"})
  void rejectsInvalidPagination(String page, String size) {
    var error =
        assertThrows(BusinessException.class, () -> HistoryQuery.parse(null, null, page, size));
    assertThat(error.errorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
  }

  @Test
  void roundsUpPartialPagesAndAvoidsIntegerOverflowOnLargeOffsets() {
    var query = HistoryQuery.parse(null, null, "1", "1");
    assertThat(query.result(List.of("item"), 2).hasNext()).isFalse();
    assertThat(query.result(List.of("item"), 3).hasNext()).isTrue();
    var last = HistoryQuery.parse(null, null, "2147483647", "100");
    assertThat(last.offset()).isEqualTo(214748364700L);
    var page = last.result(List.of(), 101);
    assertThat(page.totalPages()).isEqualTo(2);
    assertThat(page.hasNext()).isFalse();
  }
}

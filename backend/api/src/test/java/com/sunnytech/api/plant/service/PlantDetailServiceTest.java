package com.sunnytech.api.plant.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sunnytech.api.plant.repository.PlantDetailRepository;
import com.sunnytech.api.plant.repository.PlantDetailRepository.Detail;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PlantDetailServiceTest {
  @ParameterizedTest
  @CsvSource({
    "ACTIVE,ACTIVE,2026-12-01T00:00:00,2026-12-02T00:00:00,true,true",
    "SUSPENDED,ACTIVE,2026-12-01T00:00:00,2026-12-02T00:00:00,false,true",
    "CLOSED,ACTIVE,2026-12-01T00:00:00,2026-12-02T00:00:00,false,false",
    "DRAFT,ACTIVE,2026-12-01T00:00:00,2026-12-02T00:00:00,false,false",
    "ACTIVE,ACTIVE,2026-12-01T00:00:01,2026-12-02T00:00:00,false,false",
    "ACTIVE,ACTIVE,2026-11-30T00:00:00,2026-12-01T00:00:00,false,false",
    "ACTIVE,ACTIVE,2026-12-01T00:00:00,,true,true",
    "ACTIVE,ENDED,2026-12-01T00:00:00,,false,true",
    "ACTIVE,CLOSED,2026-12-01T00:00:00,,false,true"
  })
  void appliesStatusAndHalfOpenValidityAtExactBoundary(
      String status,
      String operation,
      String effective,
      String until,
      boolean buyable,
      boolean redeemable) {
    var repository = mock(PlantDetailRepository.class);
    when(repository.find(1))
        .thenReturn(
            Optional.of(
                detail(status, operation, effective, until, LocalDate.parse("2046-11-01"))));
    var service =
        new PlantDetailService(
            repository, Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC));
    var result = service.read(1);
    assertThat(result.buyable()).isEqualTo(buyable);
    assertThat(result.redeemable()).isEqualTo(redeemable);
  }

  @ParameterizedTest
  @CsvSource({
    "2026-11-30T14:59:59Z,true",
    "2026-11-30T15:00:00Z,true",
    "2026-12-01T14:59:59Z,true",
    "2026-12-01T15:00:00Z,false"
  })
  void operationEndUsesKoreanDate(String now, boolean buyable) {
    var repository = mock(PlantDetailRepository.class);
    when(repository.find(1))
        .thenReturn(
            Optional.of(
                detail(
                    "ACTIVE",
                    "ACTIVE",
                    "2026-11-01T00:00:00",
                    null,
                    LocalDate.parse("2026-12-01"))));
    var service =
        new PlantDetailService(repository, Clock.fixed(Instant.parse(now), ZoneOffset.UTC));
    assertThat(service.read(1).buyable()).isEqualTo(buyable);
    assertThat(service.read(1).redeemable()).isTrue();
  }

  private Detail detail(
      String status, String operation, String effective, String until, LocalDate end) {
    return new Detail(
        1,
        "plant",
        null,
        "제주",
        "JEJU",
        null,
        null,
        end,
        null,
        null,
        10000L,
        "v12",
        20000L,
        15000L,
        980L,
        status,
        LocalDateTime.parse(effective),
        until == null ? null : LocalDateTime.parse(until),
        operation,
        null,
        LocalDateTime.parse("2026-11-01T00:00:00"));
  }
}

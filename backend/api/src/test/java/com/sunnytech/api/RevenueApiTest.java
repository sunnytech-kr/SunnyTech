package com.sunnytech.api;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:revenue;MODE=MySQL")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql(scripts = "/db/read-api-schema.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Transactional
class RevenueApiTest {
  private static final LocalDateTime START = LocalDateTime.parse("2026-08-31T22:00");
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;

  @BeforeEach
  void prepareInputs() {
    db.update(
        "INSERT INTO plant (id, market_region, rec_weight, monthly_cost_krw, issued_at)"
            + " VALUES (1, 'LAND', 1.25, 930, ?)",
        START.minusMinutes(45).minusHours(9));
    db.update(
        """
        INSERT INTO rec_daily VALUES
          ('LAND','2026-08-01',1000,1,'COMPLETE'),
          ('LAND','2026-08-20',9999,5,'COMPLETE'),
          ('NATIONAL','2026-08-20',2000,3,'COMPLETE'),
          ('LAND','2026-09-01',6000,10,'COMPLETE'),
          ('JEJU','2026-08-20',5000,100,'COMPLETE')
        """);
  }

  @Test
  void returnsMonthlyRevenueFromMatchedHourlyPricesAndVolumeWeightedRec() throws Exception {
    generation(START.minusHours(1), 5000);
    generation(START, 100);
    generation(START.plusHours(1), 300);
    generation(START.plusHours(2), 6000);
    price("LAND", START, 50);
    price("LAND", START.plusHours(1), 150);
    price("JEJU", START, 800);

    mvc.perform(months(1, "2026-08", "2026-09"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.plantId").value(1))
        .andExpect(jsonPath("$.dataType").value("ESTIMATED"))
        .andExpect(jsonPath("$.items", hasSize(1)))
        .andExpect(jsonPath("$.items[0].month").value("2026-08"))
        .andExpect(jsonPath("$.items[0].generationKwh").value(400))
        .andExpect(jsonPath("$.items[0].smpWeightedAverageKrwPerKwh").value(125))
        .andExpect(jsonPath("$.items[0].smpRevenueKrw").value(50000))
        .andExpect(jsonPath("$.items[0].recQuantity").value(0.5))
        .andExpect(jsonPath("$.items[0].recPriceKrwPerRec").value(1750))
        .andExpect(jsonPath("$.items[0].recRevenueKrw").value(875))
        .andExpect(jsonPath("$.items[0].totalRevenueKrw").value(50875))
        .andExpect(jsonPath("$.items[0].operatingCostKrw").value(3))
        .andExpect(jsonPath("$.items[0].operatingPnlKrw").value(50872))
        .andExpect(jsonPath("$.items[0].distributableIncomeKrw").value(50872))
        .andExpect(jsonPath("$.items[0].dataStatus").value("COMPLETE"))
        .andExpect(jsonPath("$.items[0].settlementEligible").value(true));
  }

  @Test
  void usesKoreanMonthAndNextHourForUtcIssuance() throws Exception {
    var septemberStart = LocalDateTime.parse("2026-09-01T00:00");
    db.update(
        "UPDATE plant SET issued_at = ?, monthly_cost_krw = 720 WHERE id=1",
        LocalDateTime.parse("2026-08-31T15:30"));
    for (int hour = 0; hour < 720; hour++) {
      generation(septemberStart.plusHours(hour), hour == 0 ? 5000 : 1);
      price("LAND", septemberStart.plusHours(hour), 100);
    }

    mvc.perform(months(1, "2026-08", "2026-10"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].settlementEligible").value(false))
        .andExpect(jsonPath("$.items[0].operatingCostKrw").value(720))
        .andExpect(jsonPath("$.items[1].generationKwh").value(719))
        .andExpect(jsonPath("$.items[1].smpRevenueKrw").value(71900))
        .andExpect(jsonPath("$.items[1].operatingCostKrw").value(719))
        .andExpect(jsonPath("$.items[1].settlementEligible").value(true));
  }

  @Test
  void skipsIssuanceMonthWhenFirstEligibleHourFallsInNextMonth() throws Exception {
    var septemberStart = LocalDateTime.parse("2026-09-01T00:00");
    db.update(
        "UPDATE plant SET issued_at = ?, monthly_cost_krw = 720 WHERE id=1",
        LocalDateTime.parse("2026-08-31T14:30"));
    generation(septemberStart.minusHours(1), 5000);
    price("LAND", septemberStart.minusHours(1), 100);
    for (int hour = 0; hour < 720; hour++) {
      generation(septemberStart.plusHours(hour), 1);
      price("LAND", septemberStart.plusHours(hour), 100);
    }

    mvc.perform(months(1, "2026-08", "2026-10"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].generationKwh").value(nullValue()))
        .andExpect(jsonPath("$.items[0].operatingCostKrw").value(0))
        .andExpect(jsonPath("$.items[0].settlementEligible").value(false))
        .andExpect(jsonPath("$.items[1].generationKwh").value(720))
        .andExpect(jsonPath("$.items[1].smpRevenueKrw").value(72000))
        .andExpect(jsonPath("$.items[1].operatingCostKrw").value(720))
        .andExpect(jsonPath("$.items[1].settlementEligible").value(true));
  }

  @Test
  void measuredZeroKeepsOperatingLossAndClampsDistribution() throws Exception {
    db.update("UPDATE plant SET issued_at = ? WHERE id=1", START.minusHours(9));
    for (int i = 0; i < 2; i++) {
      generation(START.plusHours(i), 0);
      price("LAND", START.plusHours(i), 100);
    }
    mvc.perform(months(1, "2026-08", "2026-09"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].dataStatus").value("COMPLETE"))
        .andExpect(jsonPath("$.items[0].smpRevenueKrw").value(0))
        .andExpect(jsonPath("$.items[0].recRevenueKrw").value(0))
        .andExpect(jsonPath("$.items[0].operatingPnlKrw").value(-3))
        .andExpect(jsonPath("$.items[0].distributableIncomeKrw").value(0));
  }

  @Test
  void missingPriceLeavesIndependentFieldsAvailable() throws Exception {
    generation(START, 100);
    generation(START.plusHours(1), 300);
    price("LAND", START, 50);
    price("JEJU", START.plusHours(1), 150);
    mvc.perform(months(1, "2026-08", "2026-09"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].generationKwh").value(400))
        .andExpect(jsonPath("$.items[0].recRevenueKrw").value(875))
        .andExpect(jsonPath("$.items[0].smpRevenueKrw").value(nullValue()))
        .andExpect(jsonPath("$.items[0].totalRevenueKrw").value(nullValue()))
        .andExpect(jsonPath("$.items[0].distributableIncomeKrw").value(nullValue()))
        .andExpect(jsonPath("$.items[0].settlementEligible").value(false));
  }

  @ParameterizedTest
  @CsvSource({
    "2026-08,2026-08",
    "2026-09,2026-08",
    "2026-13,2027-01",
    "2026-8,2026-09",
    "2020-01,2025-02",
    "0999-12,1000-01",
    "9999-12,+10000-01"
  })
  void rejectsInvalidPeriods(String from, String to) throws Exception {
    mvc.perform(months(1, from, to))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
  }

  @Test
  void requiresEndMonth() throws Exception {
    mvc.perform(get("/api/v1/plants/1/revenue").param("fromMonth", "2026-08"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
  }

  @Test
  void unknownPlantReturnsNotFound() throws Exception {
    mvc.perform(months(9, "2026-08", "2026-09"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("PLANT_NOT_FOUND"))
        .andExpect(jsonPath("$.message").doesNotHaveJsonPath());
  }

  @Test
  void acceptsExactlySixtyMonths() throws Exception {
    mvc.perform(months(1, "2020-01", "2025-01"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items", hasSize(60)));
  }

  @ParameterizedTest
  @CsvSource({"abc", "9223372036854775808", "0", "-1"})
  void invalidPlantIdsKeepPeriodErrorCode(String id) throws Exception {
    mvc.perform(
            get("/api/v1/plants/" + id + "/revenue")
                .param("fromMonth", "2026-08")
                .param("toMonth", "2026-09"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
  }

  @Test
  void utcIssuanceAtMonthEndUsesKoreanMonthAndNextWholeHour() throws Exception {
    db.update(
        "UPDATE plant SET issued_at = ? WHERE id=1", LocalDateTime.parse("2026-08-31T15:30:00"));
    var monthStart = LocalDateTime.parse("2026-09-01T00:00:00");
    generation(monthStart, 100000);
    price("LAND", monthStart, 100);
    for (int hour = 1; hour < 720; hour++) {
      generation(monthStart.plusHours(hour), 1);
      price("LAND", monthStart.plusHours(hour), 100);
    }

    mvc.perform(months(1, "2026-08", "2026-10"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].settlementEligible").value(false))
        .andExpect(jsonPath("$.items[1].month").value("2026-09"))
        .andExpect(jsonPath("$.items[1].generationKwh").value(719))
        .andExpect(jsonPath("$.items[1].operatingCostKrw").value(929))
        .andExpect(jsonPath("$.items[1].dataStatus").value("COMPLETE"))
        .andExpect(jsonPath("$.items[1].settlementEligible").value(true));
  }

  private void generation(LocalDateTime hour, int kwh) {
    db.update("INSERT INTO generation_hourly VALUES (1, ?, ?, 'COMPLETE')", hour, kwh);
  }

  private void price(String region, LocalDateTime hour, int value) {
    db.update("INSERT INTO smp_hourly VALUES (?, ?, ?, 'COMPLETE')", region, hour, value);
  }

  private MockHttpServletRequestBuilder months(long plantId, String from, String to) {
    return get("/api/v1/plants/{plantId}/revenue", plantId)
        .param("fromMonth", from)
        .param("toMonth", to);
  }
}

package com.sunnytech.api;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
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

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:generation;MODE=MySQL")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql(scripts = "/db/read-api-schema.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class GenerationApiTest {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;

  @BeforeEach
  void prepareTables() {
    db.update("DELETE FROM generation_hourly");
    db.update("DELETE FROM plant");
    db.update("INSERT INTO plant(id) VALUES (1), (2)");
  }

  @Test
  void publicTotalIncludesOnlyRequestedPlantAndHalfOpenKstDateRange() throws Exception {
    var start = LocalDateTime.parse("2026-01-01T00:00");
    put(1, start.minusHours(1), "100");
    put(2, start, "100");
    for (int hour = 0; hour < 24; hour++) {
      put(1, start.plusHours(hour), hour == 0 ? "0" : "0.125");
    }
    put(1, start.plusDays(1), "100");

    mvc.perform(period(1, "2026-01-01", "2026-01-02"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.plantId").value(1))
        .andExpect(jsonPath("$.granularity").value("TOTAL"))
        .andExpect(jsonPath("$.unit").value("kWh"))
        .andExpect(jsonPath("$.dataType").value("SOURCE"))
        .andExpect(jsonPath("$.dataStatus").value("COMPLETE"))
        .andExpect(jsonPath("$.dataAsOf").value("2026-01-01"))
        .andExpect(jsonPath("$.totalGenerationKwh").value(2.875))
        .andExpect(jsonPath("$.items", hasSize(0)));
  }

  @Test
  void hourlyDistinguishesObservedZeroExplicitMissingAndAbsentRow() throws Exception {
    var start = LocalDateTime.parse("2026-01-01T00:00");
    put(1, start, "0");
    put(1, start.plusHours(1), null);
    mvc.perform(period(1, "2026-01-01", "2026-01-02").param("granularity", "HOURLY"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.dataStatus").value("PARTIAL"))
        .andExpect(jsonPath("$.totalGenerationKwh").value(0))
        .andExpect(jsonPath("$.items", hasSize(24)))
        .andExpect(jsonPath("$.items[0].period").value("2026-01-01T00:00:00+09:00"))
        .andExpect(jsonPath("$.items[0].generationKwh").value(0))
        .andExpect(jsonPath("$.items[0].dataStatus").value("COMPLETE"))
        .andExpect(jsonPath("$.items[1].generationKwh").value(nullValue()))
        .andExpect(jsonPath("$.items[1].dataStatus").value("UNAVAILABLE"))
        .andExpect(jsonPath("$.items[2].generationKwh").value(nullValue()))
        .andExpect(jsonPath("$.items[23].period").value("2026-01-01T23:00:00+09:00"));
  }

  @ParameterizedTest
  @CsvSource({"DAILY,2026-01-31,2026-02-01", "MONTHLY,2026-01,2026-02"})
  void eachBucketUsesOnlyHoursInsideRequestedWindow(String granularity, String first, String second)
      throws Exception {
    var start = LocalDateTime.parse("2026-01-31T00:00");
    for (int hour = 0; hour < 24; hour++) {
      put(1, start.plusHours(hour), "1");
    }
    mvc.perform(period(1, "2026-01-31", "2026-02-02").param("granularity", granularity))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items", hasSize(2)))
        .andExpect(jsonPath("$.items[0].period").value(first))
        .andExpect(jsonPath("$.items[0].dataStatus").value("COMPLETE"))
        .andExpect(jsonPath("$.items[0].generationKwh").value(24))
        .andExpect(jsonPath("$.items[1].period").value(second))
        .andExpect(jsonPath("$.items[1].dataStatus").value("UNAVAILABLE"))
        .andExpect(jsonPath("$.items[1].generationKwh").value(nullValue()));
  }

  @Test
  void existingPlantWithEmptyPeriodHasNoTotalOrObservationDate() throws Exception {
    mvc.perform(period(1, "2026-01-01", "2026-01-02"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.dataStatus").value("UNAVAILABLE"))
        .andExpect(jsonPath("$.totalGenerationKwh").value(nullValue()))
        .andExpect(jsonPath("$.dataAsOf").value(nullValue()));
  }

  @ParameterizedTest
  @CsvSource({
    "2026-01-01,2026-01-01,TOTAL",
    "2026-01-02,2026-01-01,TOTAL",
    "2026-02-30,2026-03-01,TOTAL",
    "2026-01-01,2026-01-02,WEEKLY",
    "2026-01-01,2026-02-02,HOURLY",
    "2024-01-01,2025-01-02,DAILY",
    "2020-01-01,2025-01-02,MONTHLY",
    "2020-01-01,2025-01-02,TOTAL",
    "0999-12-31,1000-01-01,TOTAL",
    "9999-12-31,+10000-01-01,TOTAL",
    "+999999999-12-31,+999999999-12-31,TOTAL"
  })
  void rejectsInvalidPeriod(String from, String to, String granularity) throws Exception {
    mvc.perform(period(1, from, to).param("granularity", granularity))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
  }

  @Test
  void missingEndDateIsInvalid() throws Exception {
    mvc.perform(get("/api/v1/plants/1/generation").param("from", "2026-01-01"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_PERIOD"))
        .andExpect(jsonPath("$.message").doesNotHaveJsonPath());
  }

  @Test
  void returnsNotFoundForUnknownPlant() throws Exception {
    mvc.perform(period(3, "2026-01-01", "2026-01-02"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("PLANT_NOT_FOUND"));
  }

  @ParameterizedTest
  @CsvSource({"abc", "9223372036854775808", "0", "-1"})
  void invalidPlantIdsKeepPeriodErrorCode(String id) throws Exception {
    mvc.perform(
            get("/api/v1/plants/" + id + "/generation")
                .param("from", "2026-01-01")
                .param("to", "2026-01-02"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
  }

  private MockHttpServletRequestBuilder period(long plant, String from, String to) {
    return get("/api/v1/plants/{plantId}/generation", plant).param("from", from).param("to", to);
  }

  private void put(long plant, LocalDateTime hour, String value) {
    db.update(
        "INSERT INTO generation_hourly (plant_id, hour_at, generation_kwh, data_status) VALUES (?,"
            + " ?, ?, ?)",
        plant,
        hour,
        value == null ? null : new BigDecimal(value),
        value == null ? "UNAVAILABLE" : "COMPLETE");
  }
}

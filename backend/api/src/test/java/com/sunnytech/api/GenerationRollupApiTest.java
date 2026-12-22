package com.sunnytech.api;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:generationRollup;MODE=MySQL",
      "generation.rollup.read-enabled=true"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql(scripts = "/db/read-api-schema.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class GenerationRollupApiTest {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;

  @BeforeEach
  void seed() {
    db.execute("CREATE TABLE IF NOT EXISTS generation_dirty(plant_id BIGINT,month_at DATE)");
    db.execute(
        "CREATE TABLE IF NOT EXISTS generation_daily(plant_id BIGINT,day_at DATE,latest TIMESTAMP,hours_known BIGINT,kwh DECIMAL(34,9))");
    db.execute(
        "CREATE TABLE IF NOT EXISTS generation_monthly(plant_id BIGINT,month_at DATE,latest TIMESTAMP,hours_known BIGINT,kwh DECIMAL(34,9))");
    db.update("DELETE FROM generation_dirty");
    db.update("DELETE FROM generation_daily");
    db.update("DELETE FROM generation_monthly");
    db.update("DELETE FROM generation_hourly");
    db.update("DELETE FROM plant");
    db.update("INSERT INTO plant(id) VALUES (1)");
    db.update(
        """
        INSERT INTO generation_daily VALUES
          (1,'2025-12-30','2025-12-30 23:00:00',24,100),
          (1,'2025-12-31','2025-12-31 23:00:00',24,0),
          (1,'2026-01-01','2026-01-01 22:00:00',23,3.125),
          (1,'2026-01-02','2026-01-02 23:00:00',24,7),
          (2,'2026-01-01','2026-01-01 23:00:00',24,999)
        """);
    db.update("INSERT INTO generation_dirty VALUES (2,'2026-01-01'),(1,'2026-02-01')");
  }

  @Test
  void partialMonthsRegroupOnlyRequestedDaysAcrossYearBoundary() throws Exception {
    read("2025-12-31", "2026-01-02", "MONTHLY")
        .andExpect(jsonPath("$.totalGenerationKwh").value(3.125))
        .andExpect(jsonPath("$.items[0].dataStatus").value("COMPLETE"))
        .andExpect(jsonPath("$.items[0].generationKwh").value(0))
        .andExpect(jsonPath("$.items[1].dataStatus").value("PARTIAL"))
        .andExpect(jsonPath("$.dataAsOf").value("2026-01-01"));
    read("2026-01-01", "2026-01-04", "DAILY")
        .andExpect(jsonPath("$.totalGenerationKwh").value(10.125))
        .andExpect(jsonPath("$.items[2].dataStatus").value("UNAVAILABLE"))
        .andExpect(jsonPath("$.items[2].generationKwh").value(nullValue()));
  }

  @Test
  void wholeMonthUsesMonthlyTableAndExcludesNextDirtyMonth() throws Exception {
    db.update(
        "INSERT INTO generation_monthly VALUES (1,'2026-01-01','2026-01-31 23:00:00',744,71.375)");
    read("2026-01-01", "2026-02-01", "MONTHLY")
        .andExpect(jsonPath("$.dataStatus").value("COMPLETE"))
        .andExpect(jsonPath("$.totalGenerationKwh").value(71.375));
  }

  @Test
  void dirtyMonthFallsBackForBothGranularitiesAndRawReadsRemainAvailable() throws Exception {
    db.update("INSERT INTO generation_hourly VALUES (1,'2025-12-31 13:00:00',8,'COMPLETE')");
    db.update("INSERT INTO generation_dirty VALUES (1,'2025-12-01'),(1,'2026-01-01')");
    for (String granularity : new String[] {"DAILY", "MONTHLY", "TOTAL", "HOURLY"}) {
      read("2025-12-31", "2026-01-02", granularity)
          .andExpect(jsonPath("$.totalGenerationKwh").value(8))
          .andExpect(jsonPath("$.dataAsOf").value("2025-12-31"));
    }
    db.update("DELETE FROM generation_hourly");
    read("2025-12-31", "2026-01-02", "DAILY")
        .andExpect(jsonPath("$.dataStatus").value("UNAVAILABLE"));
  }

  @Test
  void mixedRangesClipBothDirtyEdgesAndPreserveCleanMonth() throws Exception {
    db.update("INSERT INTO generation_dirty VALUES (1,'2025-12-01')");
    db.update(
        """
        INSERT INTO generation_hourly VALUES
          (1,'2025-12-30 23:00:00',100,'COMPLETE'),
          (1,'2025-12-31 13:00:00',8,'COMPLETE'),
          (1,'2026-01-01 13:00:00',123,'COMPLETE'),
          (1,'2026-02-01 00:00:00',0,'COMPLETE'),
          (1,'2026-02-02 00:00:00',99,'COMPLETE')
        """);
    for (String granularity : new String[] {"MONTHLY", "DAILY"}) {
      read("2025-12-31", "2026-02-02", granularity)
          .andExpect(jsonPath("$.totalGenerationKwh").value(18.125))
          .andExpect(jsonPath("$.items[0].generationKwh").value(8))
          .andExpect(jsonPath("$.dataAsOf").value("2026-02-01"));
    }
    read("2025-12-31", "2026-02-02", "MONTHLY")
        .andExpect(jsonPath("$.items[1].generationKwh").value(10.125))
        .andExpect(jsonPath("$.items[2].generationKwh").value(0));
  }

  @Test
  void deletedAndCorrectedMonthsBetweenCleanMonthsNeverUseStaleRollups() throws Exception {
    db.update("INSERT INTO generation_dirty VALUES (1,'2026-01-01')");
    db.update("INSERT INTO generation_hourly VALUES (1,'2026-02-01 08:00:00',3,'COMPLETE')");
    db.update(
        """
        INSERT INTO generation_monthly VALUES
          (1,'2025-12-01','2025-12-31 23:00:00',744,4),
          (1,'2026-01-01','2026-01-31 23:00:00',744,123),
          (1,'2026-02-01','2026-02-28 23:00:00',672,123),
          (1,'2026-03-01','2026-03-31 23:00:00',744,5)
        """);
    read("2025-12-01", "2026-04-01", "MONTHLY")
        .andExpect(jsonPath("$.totalGenerationKwh").value(12))
        .andExpect(jsonPath("$.items[1].dataStatus").value("UNAVAILABLE"))
        .andExpect(jsonPath("$.items[1].generationKwh").value(nullValue()))
        .andExpect(jsonPath("$.items[2].generationKwh").value(3))
        .andExpect(jsonPath("$.items[3].generationKwh").value(5));
  }

  private ResultActions read(String from, String to, String granularity) throws Exception {
    return mvc.perform(
            get("/api/v1/plants/1/generation")
                .param("from", from)
                .param("to", to)
                .param("granularity", granularity))
        .andExpect(status().isOk());
  }
}

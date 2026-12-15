package com.sunnytech.api;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:SmpApiTest;MODE=MySQL")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql(scripts = "/db/read-api-schema.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Transactional
class SmpApiTest {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  private static final String URL = "/api/v1/market/smp";
  private static final String RANGE = "?from=2026-08-01&to=2026-08-02";

  @Test
  void respectsRegionsAndAveragesFullDays() throws Exception {
    for (int i = 0; i < 24; i++)
      db.update(
          "INSERT INTO smp_hourly VALUES ('LAND',?,?,'COMPLETE')",
          java.time.LocalDateTime.parse("2026-08-01T00:00").plusHours(i),
          i);
    db.update(
        "INSERT INTO smp_hourly VALUES"
            + " ('JEJU','2026-08-01',900,'COMPLETE'),('MAINLAND','2026-08-01',24,'COMPLETE'),('MAINLAND','2026-08-02',777,'COMPLETE')");
    mvc.perform(get(URL + RANGE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].period").value("2026-08"))
        .andExpect(jsonPath("$.items[0].priceKrwPerKwh").value(12.5));
    mvc.perform(get(URL + RANGE + "&region=JEJU&granularity=HOURLY"))
        .andExpect(jsonPath("$.items.length()").value(24))
        .andExpect(jsonPath("$.items[0].priceKrwPerKwh").value(900))
        .andExpect(jsonPath("$.items[1].dataStatus").value("MISSING"));
  }

  @Test
  void incompleteDay() throws Exception {
    mvc.perform(get(URL + RANGE + "&granularity=DAILY"))
        .andExpect(jsonPath("$.items[0].priceKrwPerKwh").value(nullValue()))
        .andExpect(jsonPath("$.items[0].dataStatus").value("MISSING"));
  }

  @Test
  void invalid() throws Exception {
    for (String q :
        new String[] {
          "",
          "?from=abc&to=2026-08-02",
          RANGE + "&granularity=TOTAL",
          RANGE + "&region=XX",
          "?from=2020-01-01&to=2026-01-01"
        })
      mvc.perform(get(URL + q))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
  }
}

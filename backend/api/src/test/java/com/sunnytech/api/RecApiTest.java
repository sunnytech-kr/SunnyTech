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

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:RecApiTest;MODE=MySQL")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql(scripts = "/db/read-api-schema.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Transactional
class RecApiTest {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  private static final String URL = "/api/v1/market/rec";
  private static final String RANGE = "?from=2026-08-01&to=2026-08-02";

  @Test
  void weightedByVolume() throws Exception {
    db.update(
        "INSERT INTO rec_daily VALUES"
            + " ('NATIONAL','2026-08-01',1000,1,'COMPLETE'),('NATIONAL','2026-08-03',2000,3,'COMPLETE'),('LAND','2026-08-03',9999,88,'COMPLETE'),('NATIONAL','2026-08-04',9999,100,'COMPLETE')");
    mvc.perform(get(URL + "?from=2026-08-01&to=2026-08-04"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].priceKrwPerRec").value(1750))
        .andExpect(jsonPath("$.items[0].tradeVolume").value(4))
        .andExpect(jsonPath("$.items[0].tradingDays").value(2));
  }

  @Test
  void missingAndNonTrading() throws Exception {
    db.update(
        "INSERT INTO rec_daily VALUES"
            + " ('NATIONAL','2026-08-01',1000,0,'COMPLETE'),('NATIONAL','2026-08-02',null,null,'NON_TRADING'),('NATIONAL','2026-08-03',900,null,'COMPLETE')");
    mvc.perform(get(URL + "?from=2026-08-01&to=2026-08-05&granularity=DAILY"))
        .andExpect(jsonPath("$.items[0].priceKrwPerRec").value(nullValue()))
        .andExpect(jsonPath("$.items[0].dataStatus").value("MISSING"))
        .andExpect(jsonPath("$.items[1].dataStatus").value("NON_TRADING"))
        .andExpect(jsonPath("$.items[2].dataStatus").value("MISSING"))
        .andExpect(jsonPath("$.items[3].dataStatus").value("NO_DATA"));
  }

  @Test
  void invalid() throws Exception {
    for (String q :
        new String[] {
          "",
          "?from=abc&to=2026-08-02",
          RANGE + "&granularity=HOURLY",
          RANGE + "&region=XX",
          "?from=2020-01-01&to=2026-01-01"
        })
      mvc.perform(get(URL + q))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
  }
}

package com.sunnytech.api;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sunnytech.api.tradingstatus.dto.PlantTradingStatusRequest;
import com.sunnytech.api.tradingstatus.service.PlantTradingStatusService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:prices;MODE=MySQL")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql(scripts = "/db/read-api-schema.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Sql(
    statements = "ALTER TABLE valuation ADD COLUMN IF NOT EXISTS valued_at DATETIME(6)",
    executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Sql(
    statements = "ALTER TABLE plant ADD COLUMN updated_at DATETIME(6)",
    executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Sql(
    scripts = "/db/migration/V4__separate_admin_trading_status.sql",
    executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Transactional
class PriceHistoryApiTest {
  private static final String URL = "/api/v1/plants/{id}/prices";
  private static final String RANGE = "?from=2026-08-01&to=2026-08-02";
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired PlantTradingStatusService trading;

  @TestConfiguration
  static class TimeConfig {
    @Bean
    @Primary
    Clock historyClock() {
      return Clock.fixed(Instant.parse("2026-07-31T15:00:00Z"), ZoneOffset.UTC);
    }
  }

  @Test
  void realAdminChangesKeepPriceVersionAndUseTheirOwnTimestamp() throws Exception {
    db.update(
        """
        INSERT INTO plant(id,current_version,issued_at,admin_trading_status)
        VALUES (1,'v1','2026-07-01','ACTIVE')
        """);
    db.update("INSERT INTO valuation(id,plant_id,valued_at) VALUES (1,1,'2026-07-01')");
    db.update(
        """
        INSERT INTO plant_price VALUES
        (1,'v1',1,100,'ACTIVE','2026-07-01','2026-09-01')
        """);
    var suspend = new PlantTradingStatusRequest("SUSPENDED", "점검");
    trading.change(1, suspend);
    trading.change(1, suspend);
    trading.change(1, new PlantTradingStatusRequest("ACTIVE", "점검 완료"));
    mvc.perform(get(URL + RANGE, 1))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(2))
        .andExpect(jsonPath("$.items[0].priceVersion").value("v1"))
        .andExpect(jsonPath("$.items[0].effectiveAt").value("2026-08-01T00:00:00+09:00"))
        .andExpect(jsonPath("$.items[0].tradingStatus").value("SUSPENDED"))
        .andExpect(jsonPath("$.items[1].priceVersion").value("v1"))
        .andExpect(jsonPath("$.items[1].unitPriceKrw").value(100))
        .andExpect(jsonPath("$.items[1].tradingStatus").value("ACTIVE"));
    mvc.perform(get(URL + "?from=2026-07-01&to=2026-08-01", 1))
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].tradingStatus").value("ACTIVE"));
  }

  @Test
  void previousSuspensionSurvivesNewPriceButDoesNotLeakAcrossPlants() throws Exception {
    db.update("INSERT INTO plant(id) VALUES (1),(2)");
    db.update("INSERT INTO valuation(id,plant_id) VALUES (1,1),(2,2)");
    db.update(
        """
        INSERT INTO plant_price VALUES
        (1,'v1',1,100,'ACTIVE','2026-07-01',null),
        (1,'v2',1,110,'ACTIVE','2026-08-01',null),
        (2,'v1',2,120,'ACTIVE','2026-07-01',null)
        """);
    db.update(
        """
        INSERT INTO plant_trading_status_history
        (plant_id,previous_status,status,reason,price_version,changed_at) VALUES
        (1,'ACTIVE','SUSPENDED','test','v1','2026-07-30'),
        (2,'ACTIVE','SUSPENDED','test','v1','2026-08-01')
        """);
    mvc.perform(get(URL + RANGE, 1))
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].priceVersion").value("v2"))
        .andExpect(jsonPath("$.items[0].tradingStatus").value("SUSPENDED"));
  }

  @Test
  void versionsByEffectiveTime() throws Exception {
    db.update("INSERT INTO plant(id) VALUES (1),(2)");
    db.update(
        """
        INSERT INTO valuation(id,plant_id,valued_at) VALUES
        (1,1,'2026-07-20 00:00:00'),(2,2,null)
        """);
    db.update(
        """
        INSERT INTO plant_price VALUES
        (1,'v1',1,100,'ACTIVE','2026-07-31 14:59:59',null),
        (1,'v2',1,100,'SUSPENDED','2026-07-31 15:00:00','2026-08-01 02:00:00'),
        (1,'v3',1,100,'ACTIVE','2026-08-01 02:00:00',null),
        (1,'v4',1,150,'ACTIVE','2026-08-01 15:00:00',null),
        (2,'v1',2,990,'ACTIVE','2026-08-01 02:00:00',null)
        """);
    mvc.perform(get(URL + RANGE, 1))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.priceType").value("DCF_VALUATION"))
        .andExpect(jsonPath("$.items.length()").value(2))
        .andExpect(jsonPath("$.items[0].priceVersion").value("v2"))
        .andExpect(jsonPath("$.items[0].tradingStatus").value("SUSPENDED"))
        .andExpect(jsonPath("$.items[0].valuedAt").value("2026-07-20T09:00:00+09:00"))
        .andExpect(jsonPath("$.items[0].effectiveAt").value("2026-08-01T00:00:00+09:00"))
        .andExpect(jsonPath("$.items[1].validUntilAt").value(nullValue()));
  }

  @Test
  void unknownPlant() throws Exception {
    mvc.perform(get(URL + RANGE, 9))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("PLANT_NOT_FOUND"));
  }

  @Test
  void emptyHistory() throws Exception {
    db.update("INSERT INTO plant(id) VALUES (9)");
    mvc.perform(get(URL + RANGE, 9))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty());
  }

  @Test
  void invalid() throws Exception {
    for (String query :
        new String[] {"", "?from=2026-08-01&to=2026-08-01", "?from=2020-01-01&to=2025-01-02"}) {
      mvc.perform(get(URL + query, 1))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
    }
    mvc.perform(get(URL + RANGE, "abc"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
  }
}

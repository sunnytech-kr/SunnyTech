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

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:PlantListApiTest;MODE=MySQL")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql(
    scripts = "/db/read-api-schema.sql",
    statements = "ALTER TABLE plant ADD COLUMN admin_trading_status VARCHAR(32)",
    executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Transactional
class PlantListApiTest {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;

  @BeforeEach
  void data() {
    db.execute("ALTER TABLE valuation ADD COLUMN IF NOT EXISTS risk_level VARCHAR(32)");
    db.update(
        "INSERT INTO plant(id,name,region,capacity_kw,current_version,total_issued_units,issued_at)"
            + " VALUES"
            + " (1,'Alpha','A',100.375,'v2',200,'2025-01-01'),(2,'Beta','B',3,'v1',20,'2025-01-01'),(3,'Draft','A',1,'v1',10,null)");
    db.update(
        "INSERT INTO plant_price(plant_id,version,valuation_id,unit_price_krw,trading_status)"
            + " VALUES"
            + " (1,'v1',9,99999,'CLOSED'),(1,'v2',1,10000,'ACTIVE'),(2,'v1',2,20000,'SUSPENDED'),(3,'v1',3,500,'ACTIVE')");
    db.update(
        "INSERT INTO valuation(id,plant_id,forecast_id,annual_dividend_per_unit_krw,risk_level)"
            + " VALUES (1,1,1,980,'LOW')");
    db.update("INSERT INTO forecast VALUES (1,1,'2025-01-01 16:00:00')");
    db.update("INSERT INTO account VALUES (1,1,'TRADING'),(2,1,'PERSONAL')");
    db.update("INSERT INTO holding VALUES (1,1,50),(2,1,150)");
  }

  @Test
  void closedPlantExcludedFromSearchAndPageCountWhileSuspendedRemains() throws Exception {
    db.update("UPDATE plant_price SET trading_status='CLOSED' WHERE plant_id=1");
    mvc.perform(get("/api/v1/plants?size=1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.totalPages").value(1))
        .andExpect(jsonPath("$.hasNext").value(false))
        .andExpect(jsonPath("$.items[0].plantId").value(2));
    mvc.perform(get("/api/v1/plants?keyword=Alpha"))
        .andExpect(jsonPath("$.totalElements").value(0))
        .andExpect(jsonPath("$.items").isEmpty());
  }

  @Test
  void publishedAndFiltered() throws Exception {
    mvc.perform(get("/api/v1/plants?keyword=ALP&region=A&riskLevel=LOW&minDividendYieldPct=9.8"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.items[0].availableUnits").value(50))
        .andExpect(jsonPath("$.items[0].unitPriceKrw").value(10000))
        .andExpect(jsonPath("$.items[0].capacityKw").value(100.375))
        .andExpect(jsonPath("$.items[0].expectedAnnualDividendYieldPct").value(9.8))
        .andExpect(jsonPath("$.items[0].dataAsOf").value("2025-01-02"));
  }

  @Test
  void latestSuccessfulDividendDrivesDisplayFilterAndOrderWithoutPriceChange() throws Exception {
    db.update(
        """
        INSERT INTO valuation(id,plant_id,annual_dividend_per_unit_krw,valuation_status,valued_at)
        VALUES (2,2,2200,'SUCCESS','2025-02-01'), (3,1,1200,'SUCCESS','2025-03-01'),
               (4,1,500,'SUCCESS','2025-02-01'), (5,1,2000,'FAILED','2025-04-01')
        """);
    mvc.perform(get("/api/v1/plants?sortBy=DIVIDEND_YIELD&sortDirection=DESC"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].plantId").value(1))
        .andExpect(jsonPath("$.items[0].expectedAnnualDividendYieldPct").value(12.0))
        .andExpect(jsonPath("$.items[1].expectedAnnualDividendYieldPct").value(11.0));
    mvc.perform(get("/api/v1/plants?minDividendYieldPct=12&riskLevel=LOW"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.items[0].plantId").value(1));
  }

  @Test
  void countsByPriceRiskAndLatestYieldIndependentlyWhenValuationsTie() throws Exception {
    db.update(
        """
        INSERT INTO valuation(id,plant_id,annual_dividend_per_unit_krw,risk_level,valuation_status,valued_at)
        VALUES (7,1,500,'HIGH','SUCCESS','2025-03-01'),
               (8,1,1400,'HIGH','SUCCESS','2025-03-01'),
               (9,1,1900,'HIGH','FAILED','2025-04-01')
        """);
    mvc.perform(get("/api/v1/plants?keyword=alpha&size=1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.items[0].unitPriceKrw").value(10000))
        .andExpect(jsonPath("$.items[0].expectedAnnualDividendYieldPct").value(14.0));
    mvc.perform(get("/api/v1/plants?riskLevel=LOW"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.items[0].plantId").value(1));
    mvc.perform(get("/api/v1/plants?minDividendYieldPct=14"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.items[0].plantId").value(1));
    mvc.perform(get("/api/v1/plants?minDividendYieldPct=15"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(0))
        .andExpect(jsonPath("$.items").isEmpty());
  }

  @Test
  void paginates() throws Exception {
    mvc.perform(get("/api/v1/plants?sortBy=PRICE&sortDirection=DESC&size=1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalPages").value(2))
        .andExpect(jsonPath("$.hasNext").value(true))
        .andExpect(jsonPath("$.items[0].plantId").value(2))
        .andExpect(jsonPath("$.items[0].expectedAnnualDividendYieldPct").value(nullValue()));
    mvc.perform(get("/api/v1/plants?sortBy=DIVIDEND_YIELD&page=1&size=1"))
        .andExpect(jsonPath("$.items[0].plantId").value(2));
    mvc.perform(get("/api/v1/plants?page=10"))
        .andExpect(jsonPath("$.totalElements").value(2))
        .andExpect(jsonPath("$.items").isEmpty());
  }

  @Test
  void invalid() throws Exception {
    for (String q :
        new String[] {
          "size=101", "page=-1", "minDividendYieldPct=abc", "sortBy=SQL", "sortDirection=DESCX"
        })
      mvc.perform(get("/api/v1/plants?" + q))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
  }
}

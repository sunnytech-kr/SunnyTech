package com.sunnytech.api;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.sunnytech.api.plantadmin.service.PlantAdminService;
import org.apache.ibatis.session.SqlSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:plantdetail;MODE=MySQL")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql(
    scripts = "/db/read-api-schema.sql",
    statements = {
      "ALTER TABLE plant ADD COLUMN admin_trading_status VARCHAR(32)",
      "ALTER TABLE plant ADD COLUMN discount_rate_pct DECIMAL(12,6)",
      "ALTER TABLE plant ADD COLUMN target_initial_price_krw BIGINT",
      "ALTER TABLE plant ADD COLUMN updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)"
    },
    executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Transactional
class PlantDetailApiTest {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired SqlSession session;
  @Autowired PlantAdminService admin;

  @BeforeEach
  void prepare() {
    db.update(
        """
        INSERT INTO plant (id, name, description, region, capacity_kw, operation_start_date,
          operation_end_date, rec_weight, monthly_cost_krw, current_version, total_issued_units,
          operation_status, issued_at) VALUES (1, '써니솔라 1호', '공개 발전실적 기반 가상 발전소', 'JEONNAM',
          100, '2026-11-01', '2099-11-01', 1, 300000, 'v12', 20000, 'ACTIVE', '2026-11-01')
        """);
    db.update(
        """
        INSERT INTO plant_price VALUES
          (1, 'v11', 11, 9000, 'CLOSED', '2020-12-01', NULL),
          (1, 'v12', 12, 10000, 'ACTIVE', '2020-12-01', '2099-12-02')
        """);
    db.update(
        "INSERT INTO valuation(id,plant_id,forecast_id,annual_dividend_per_unit_krw)"
            + " VALUES (11,1,11,9999), (12,1,12,980)");
    db.update("INSERT INTO forecast VALUES (11,1,'2026-09-30'), (12,1,'2026-08-30T15:00:00')");
    db.update("INSERT INTO account VALUES (1,1,'TRADING'), (2,1,'DIVIDEND'), (3,NULL,'USER')");
    db.update("INSERT INTO holding VALUES (1,1,15000), (2,1,200), (3,1,4800)");
  }

  @Test
  void publicDetailUsesCurrentPriceAndItsForecastAndTradingInventory() throws Exception {
    mvc.perform(get("/api/v1/plants/1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.plantId").value(1))
        .andExpect(jsonPath("$.name").value("써니솔라 1호"))
        .andExpect(jsonPath("$.description").value("공개 발전실적 기반 가상 발전소"))
        .andExpect(jsonPath("$.region").value("JEONNAM"))
        .andExpect(jsonPath("$.marketRegion").hasJsonPath())
        .andExpect(jsonPath("$.marketRegion").value(nullValue()))
        .andExpect(jsonPath("$.capacityKw").value(100))
        .andExpect(jsonPath("$.operationStartDate").value("2026-11-01"))
        .andExpect(jsonPath("$.operationEndDate").value("2099-11-01"))
        .andExpect(jsonPath("$.recWeight").value(1))
        .andExpect(jsonPath("$.monthlyOperatingCostKrw").value(300000))
        .andExpect(jsonPath("$.unitPriceKrw").value(10000))
        .andExpect(jsonPath("$.priceVersion").value("v12"))
        .andExpect(jsonPath("$.totalUnits").value(20000))
        .andExpect(jsonPath("$.availableUnits").value(15000))
        .andExpect(jsonPath("$.expectedAnnualDividendYieldPct").value(9.8))
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(jsonPath("$.buyable").value(true))
        .andExpect(jsonPath("$.redeemable").value(true))
        .andExpect(jsonPath("$.priceUpdatedAt").value("2020-12-01T09:00:00+09:00"))
        .andExpect(jsonPath("$.validUntilAt").value("2099-12-02T09:00:00+09:00"))
        .andExpect(jsonPath("$.operationStatus").value("ACTIVE"))
        .andExpect(jsonPath("$.dataAsOf").value("2026-08-31"))
        .andExpect(jsonPath("$.dataType").value("ESTIMATED"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"LAND", "MAINLAND"})
  void exposesCanonicalMainlandMarket(String stored) throws Exception {
    db.update("UPDATE plant SET market_region=? WHERE id=1", stored);
    mvc.perform(get("/api/v1/plants/1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.marketRegion").value("MAINLAND"));
  }

  @Test
  void unsupportedMarketIsNotInferredFromDisplayRegion() throws Exception {
    db.update("UPDATE plant SET region='제주', market_region='UNKNOWN' WHERE id=1");
    mvc.perform(get("/api/v1/plants/1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.marketRegion").hasJsonPath())
        .andExpect(jsonPath("$.marketRegion").value(nullValue()));
  }

  @Test
  void editingDisplayRegionDoesNotChangeTheSmpMarket() throws Exception {
    db.update("UPDATE plant SET region='제주', market_region='JEJU' WHERE id=1");
    mvc.perform(get("/api/v1/plants/1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.region").value("JEJU"))
        .andExpect(jsonPath("$.marketRegion").value("JEJU"));

    admin.update(1, JsonNodeFactory.instance.objectNode().put("region", "서귀포시"));
    mvc.perform(get("/api/v1/plants/1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.region").value("서귀포시"))
        .andExpect(jsonPath("$.marketRegion").value("JEJU"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "-1", "abc", "1.2", "9223372036854775808"})
  void rejectsInvalidIds(String id) throws Exception {
    mvc.perform(get("/api/v1/plants/" + id))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_PLANT_ID"));
  }

  @Test
  void missingPlantReturns404() throws Exception {
    mvc.perform(get("/api/v1/plants/9223372036854775807"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("PLANT_NOT_FOUND"));
  }

  @Test
  void unissuedPlantRemainsVisibleWithoutInventingPricesOrInventory() throws Exception {
    db.update("INSERT INTO plant(id,name,operation_status) VALUES (2,'미발행','REGISTERED')");
    mvc.perform(get("/api/v1/plants/2"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("DRAFT"))
        .andExpect(jsonPath("$.marketRegion").hasJsonPath())
        .andExpect(jsonPath("$.marketRegion").value(nullValue()))
        .andExpect(jsonPath("$.unitPriceKrw").value(nullValue()))
        .andExpect(jsonPath("$.priceVersion").value(nullValue()))
        .andExpect(jsonPath("$.totalUnits").value(nullValue()))
        .andExpect(jsonPath("$.availableUnits").value(nullValue()))
        .andExpect(jsonPath("$.expectedAnnualDividendYieldPct").value(nullValue()))
        .andExpect(jsonPath("$.dataAsOf").value(nullValue()))
        .andExpect(jsonPath("$.buyable").value(false))
        .andExpect(jsonPath("$.redeemable").value(false));
  }

  @Test
  void latestSuccessfulDividendUsesCurrentUnitPrice() throws Exception {
    db.update(
        "INSERT INTO valuation(id,plant_id,annual_dividend_per_unit_krw,valued_at) VALUES"
            + " (13,1,1234,'2025-02-01')");
    mvc.perform(get("/api/v1/plants/1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.priceVersion").value("v12"))
        .andExpect(jsonPath("$.expectedAnnualDividendYieldPct").value(12.34));
  }

  @Test
  void unchangedPriceReflectsNewSuccessfulDividendAndIgnoresLaterFailure() throws Exception {
    db.update("UPDATE plant_price SET unit_price_krw=1000 WHERE plant_id=1 AND version='v12'");
    db.update("UPDATE valuation SET annual_dividend_per_unit_krw=50 WHERE id=12");
    mvc.perform(get("/api/v1/plants/1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.unitPriceKrw").value(1000))
        .andExpect(jsonPath("$.expectedAnnualDividendYieldPct").value(5.0));

    db.update(
        """
        INSERT INTO valuation(id,plant_id,annual_dividend_per_unit_krw,valued_at,valuation_status)
        VALUES (13,1,60,'2025-02-01','SUCCESS'), (14,1,NULL,'2025-03-01','FAILED')
        """);
    // The test transaction shares a MyBatis session across both HTTP requests.
    session.clearCache();
    mvc.perform(get("/api/v1/plants/1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.priceVersion").value("v12"))
        .andExpect(jsonPath("$.unitPriceKrw").value(1000))
        .andExpect(jsonPath("$.expectedAnnualDividendYieldPct").value(6.0));
  }

  @Test
  void missingForecastDoesNotHideCurrentPrice() throws Exception {
    db.update("UPDATE valuation SET forecast_id=NULL WHERE id=12");
    mvc.perform(get("/api/v1/plants/1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.unitPriceKrw").value(10000))
        .andExpect(jsonPath("$.dataAsOf").value(nullValue()));
  }
}

package com.sunnytech.api;

import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunnytech.api.forecast.AiClient;
import com.sunnytech.api.forecast.service.ForecastService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:analysis;MODE=MySQL")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql(scripts = "/db/issuance-h2.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Transactional
class AnalysisApiTest {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired ObjectMapper json;
  @MockitoBean AiClient ai;
  @MockitoBean ForecastService forecasts;
  private static final String URL = "/api/v1/plants/1/analysis";

  @BeforeEach
  void setup() {
    db.update(
        "INSERT INTO"
            + " plant(id,source_code,external_id,name,rec_weight,monthly_cost_krw,total_issued_units)"
            + " VALUES (1,'KOEN','x','solar',1,300000,20000)");
    db.update(
        "INSERT INTO forecast"
            + " (id,plant_id,as_of,data_as_of,start_month,horizon_months,model_version,input_hash,inputs_json,assumptions_json)"
            + " VALUES (1,1,'2026-12-02"
            + " 00:00:00','2026-08-31','2026-12-01',12,'seasonal-baseline-v1','a','{}','{}')");
    for (int i = 0; i < 12; i++)
      db.update(
          "INSERT INTO forecast_month VALUES (1,?,10000,120,70000)",
          LocalDate.of(2026, 12, 1).plusMonths(i));
    db.update(
        "INSERT INTO"
            + " valuation(id,plant_id,forecast_id,estimated_plant_value_krw,discount_rate_pct,annual_dividend_per_unit_krw,valuation_status,analysis_status,valued_at)"
            + " VALUES (1,1,1,200000000,8,980,'SUCCESS','NOT_REQUESTED','2026-12-02')");
    db.update(
        "INSERT INTO plant_price VALUES"
            + " (1,'v1',1,10000,'ACTIVE','INITIAL_ISSUANCE','2026-12-02',NULL)");
    db.update("UPDATE plant SET current_version='v1'");
  }

  @Test
  void fallbackPreservesNumbers() throws Exception {
    db.update("UPDATE forecast SET warnings_json = ?", "[\"SHORT_HISTORY\"]");
    when(ai.post(anyString(), any())).thenThrow(new IllegalStateException());
    mvc.perform(get(URL).param("units", "100").param("horizonMonths", "3"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.warnings[0]").value("SHORT_HISTORY"))
        .andExpect(jsonPath("$.forecastGenerationKwh").value(30000))
        .andExpect(jsonPath("$.estimatedSmpRevenueKrw").value(3600000))
        .andExpect(jsonPath("$.estimatedRecRevenueKrw").value(2100000))
        .andExpect(jsonPath("$.estimatedOperatingCostKrw").value(900000))
        .andExpect(jsonPath("$.estimatedDistributableIncomeKrw").value(4800000))
        .andExpect(jsonPath("$.estimatedDividendKrw").value(24000))
        .andExpect(jsonPath("$.estimatedUnitValueKrw").value(10000))
        .andExpect(jsonPath("$.expectedAnnualDividendYieldPct").value(9.8))
        .andExpect(jsonPath("$.riskLevel").value(nullValue()))
        .andExpect(jsonPath("$.analysisStatus").value("FALLBACK"));
  }

  @Test
  void analysisUsesRiskHistoryAndRejectsChangedNumbers() throws Exception {
    var history =
        IntStream.range(0, 12)
            .mapToObj(
                i ->
                    new ForecastService.Month(
                        YearMonth.of(2025, 9).plusMonths(i),
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        BigDecimal.ONE))
            .toList();
    when(forecasts.history(eq(1L), any())).thenReturn(history);
    when(ai.post(eq("/internal/v1/risk-analysis"), any()))
        .thenReturn(
            json.createObjectNode()
                .put("plantId", 1)
                .put("riskLevel", "MEDIUM")
                .put("riskScore", 42.5));
    when(ai.post(eq("/internal/v1/plant-analysis"), any()))
        .thenReturn(
            json.createObjectNode()
                .put("plantId", 1)
                .put("status", "COMPLETED")
                .put("summary", "배당률은 20%입니다."),
            json.createObjectNode()
                .put("plantId", 1)
                .put("status", "COMPLETED")
                .put("summary", "배당률은 9.8%입니다."));
    mvc.perform(get(URL))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.riskLevel").value("MEDIUM"))
        .andExpect(jsonPath("$.analysisStatus").value("FALLBACK"));
    mvc.perform(get(URL))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.analysisStatus").value("COMPLETED"))
        .andExpect(jsonPath("$.estimatedDividendKrw").value(960));
    assertEquals("MEDIUM", db.queryForObject("SELECT risk_level FROM valuation", String.class));
    verify(ai, times(1)).post(eq("/internal/v1/risk-analysis"), any());
  }

  @Test
  void errors() throws Exception {
    mvc.perform(get(URL).param("horizonMonths", "2"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_HORIZON"));
    mvc.perform(get(URL).param("units", "0"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_QUANTITY"));
    mvc.perform(get("/api/v1/plants/2/analysis")).andExpect(status().isNotFound());
    db.update("DELETE FROM forecast_month WHERE target_month='2027-01-01'");
    mvc.perform(get(URL))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("FORECAST_UNAVAILABLE"));
    verifyNoInteractions(ai);
  }
}

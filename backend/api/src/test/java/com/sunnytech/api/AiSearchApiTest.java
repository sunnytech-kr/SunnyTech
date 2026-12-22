package com.sunnytech.api;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunnytech.api.forecast.AiClient;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:AiSearchApiTest;MODE=MySQL")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql(
    scripts = "/db/read-api-schema.sql",
    statements = "ALTER TABLE plant ADD COLUMN admin_trading_status VARCHAR(32)",
    executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Transactional
class AiSearchApiTest {
  private static final String PATH = "/internal/v1/search-conditions";
  private static final String RESPONSE =
      "{\"conditions\":{\"region\":\"JEONNAM\",\"minDividendYieldPct\":8,\"riskLevel\":\"LOW\"},\"sortBy\":\"DIVIDEND_YIELD\",\"sortDirection\":\"DESC\"}";
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired ObjectMapper mapper;
  @MockitoBean AiClient ai;

  @BeforeEach
  void data() {
    db.execute("ALTER TABLE valuation ADD COLUMN IF NOT EXISTS risk_level VARCHAR(32)");
    db.update(
        "INSERT INTO plant(id,name,region,current_version,issued_at) VALUES"
            + " (1,'Alpha','JEONNAM','v1','2025-01-01'),(2,'Beta','JEONNAM','v1','2025-01-01'),(3,'Gamma','JEONNAM','v1','2025-01-01'),(4,'Delta','JEJU','v1','2025-01-01'),(5,'Epsilon','JEONNAM','v1','2025-01-01')");
    db.update(
        "INSERT INTO plant_price(plant_id,version,valuation_id,unit_price_krw,trading_status)"
            + " SELECT id,'v1',id,10000,'ACTIVE' FROM plant");
    db.update(
        "INSERT INTO valuation(id,plant_id,forecast_id,annual_dividend_per_unit_krw,risk_level) VALUES"
            + " (1,1,null,980,'LOW'),(2,2,null,800,'LOW'),(3,3,null,799,'LOW'),(4,4,null,1300,'LOW'),(5,5,null,1100,'HIGH')");
    db.update("INSERT INTO account VALUES (1,1,'TRADING')");
    db.update("INSERT INTO holding VALUES (1,1,50)");
  }

  @Test
  void mixedRegionNamesMatchAcrossSearches() throws Exception {
    db.update("UPDATE plant SET region='서울' WHERE id=1");
    db.update("UPDATE plant SET region='SEOUL' WHERE id=2");
    db.update("UPDATE plant SET region='경기도' WHERE id=3");
    db.update("UPDATE plant SET region='자유지역' WHERE id=4");
    when(ai.post(PATH, Map.of("query", "서울")))
        .thenReturn(mapper.readTree(RESPONSE.replace("JEONNAM", "SEOUL")));
    for (var result :
        java.util.List.of(
            search("{\"query\":\"서울\"}"),
            mvc.perform(get("/api/v1/plants").param("region", "서울")),
            mvc.perform(get("/api/v1/plants").param("region", "SEOUL")))) {
      result
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.totalElements").value(2))
          .andExpect(jsonPath("$.items[*].plantId", org.hamcrest.Matchers.containsInAnyOrder(1, 2)))
          .andExpect(jsonPath("$.items[0].region").value("SEOUL"));
    }
    for (String region : java.util.List.of("GYEONGGI", "자유지역")) {
      mvc.perform(get("/api/v1/plants").param("region", region))
          .andExpect(jsonPath("$.totalElements").value(1))
          .andExpect(jsonPath("$.items[0].region").value(region));
    }
  }

  private ResultActions search(String body) throws Exception {
    return mvc.perform(
        post("/api/v1/ai/search").contentType(MediaType.APPLICATION_JSON).content(body));
  }

  @Test
  void structuredConditionsFilterAndSortBeforePaging() throws Exception {
    when(ai.post(PATH, Map.of("query", "전남 저위험 배당률 8% 이상"))).thenReturn(mapper.readTree(RESPONSE));
    search("{\"query\":\"전남 저위험 배당률 8% 이상\",\"size\":1}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conditions.region").value("JEONNAM"))
        .andExpect(jsonPath("$.sortBy").value("DIVIDEND_YIELD"))
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].plantId").value(1))
        .andExpect(jsonPath("$.items[0].availableUnits").value(50))
        .andExpect(jsonPath("$.items[0].expectedAnnualDividendYieldPct").value(9.8))
        .andExpect(jsonPath("$.totalElements").value(2))
        .andExpect(jsonPath("$.hasNext").value(true));
  }

  @Test
  void invalidInputsNeverReachAi() throws Exception {
    for (String body :
        new String[] {
          "{}",
          "{\"query\":123}",
          "{\"query\":\"  \"}",
          "{\"query\":\"test\",\"page\":-1}",
          "{\"query\":\"test\",\"size\":101}",
          "{\"query\":\"test\",\"size\":1.5}",
          "{"
        })
      search(body)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_SEARCH_QUERY"));
    verifyNoInteractions(ai);
  }

  @Test
  void unsupportedAndUntrustedConditionsFailClosed() throws Exception {
    when(ai.post(eq(PATH), any()))
        .thenThrow(new IllegalArgumentException())
        .thenReturn(
            mapper.readTree(RESPONSE.replace("DIVIDEND_YIELD", "NAME; DROP TABLE plant")),
            mapper.readTree(RESPONSE.replace("JEONNAM", "ANY")),
            mapper.readTree(RESPONSE.replace("LOW", "ANY")),
            mapper.readTree(RESPONSE.replace(":8", ":-1")),
            mapper.readTree(RESPONSE.replace("DESC", "DOWN")));
    for (int i = 0; i < 6; i++)
      search("{\"query\":\"test\"}")
          .andExpect(status().isUnprocessableEntity())
          .andExpect(jsonPath("$.code").value("UNSUPPORTED_SEARCH_CONDITION"));
  }

  @Test
  void malformedEnvelopeIsUnavailable() throws Exception {
    when(ai.post(eq(PATH), any())).thenReturn(mapper.createObjectNode());
    search("{\"query\":\"test\"}")
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("AI_SEARCH_UNAVAILABLE"));
  }

  @Test
  void outageUsesOrdinaryKeywordSearch() throws Exception {
    when(ai.post(eq(PATH), any())).thenThrow(new IllegalStateException());
    search("{\"query\":\"alp\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].name").value("Alpha"))
        .andExpect(jsonPath("$.totalElements").value(1));
    search("{\"query\":\"' OR 1=1 --\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(0));
  }
}

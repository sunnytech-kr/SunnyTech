package com.sunnytech.api;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.apache.ibatis.session.SqlSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:plantAdminList;MODE=MySQL")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql(
    scripts = "/db/read-api-schema.sql",
    statements = {
      "ALTER TABLE plant ADD COLUMN admin_trading_status VARCHAR(32)",
      "ALTER TABLE plant ADD COLUMN discount_rate_pct DECIMAL(12,6)",
      "ALTER TABLE plant ADD COLUMN target_initial_price_krw BIGINT",
      "ALTER TABLE valuation ADD COLUMN risk_level VARCHAR(32)"
    },
    executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Transactional
class PlantAdminListApiTest {
  private static final String URL = "/api/v1/admin/plants";
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired SqlSession sqlSession;

  private static MockHttpSession session(String role) {
    var session = new MockHttpSession();
    var auth =
        UsernamePasswordAuthenticationToken.authenticated(
            "member", null, AuthorityUtils.createAuthorityList("ROLE_" + role));
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(auth));
    return session;
  }

  @BeforeEach
  void setup() {
    db.update(
        """
        INSERT INTO plant(id,name,region,capacity_kw,issued_at,current_version,
            total_issued_units,admin_trading_status,operation_start_date,operation_end_date)
        VALUES (1,'Solar A','MAINLAND',10,'2020-01-01','v2',100,
                'SUSPENDED','2020-01-01','2099-01-01'),
               (2,'Beta','JEJU',20,'2020-01-01','v1',200,
                null,'2020-01-01','2099-01-01')
        """);
    db.update("INSERT INTO plant(id,name) VALUES(3,'Solar draft')");
    db.update(
        """
        INSERT INTO plant_price(plant_id,version,unit_price_krw,trading_status,effective_at)
        VALUES (1,'v1',99999,'CLOSED','2019-01-01'),(1,'v2',10000,'ACTIVE','2020-01-01'),
               (2,'v1',15000,'ACTIVE','2020-01-01')
        """);
    db.update("INSERT INTO account VALUES(1,1,'TRADING'),(2,1,'DIVIDEND'),(3,2,'TRADING')");
    db.update("INSERT INTO holding VALUES(1,1,35),(2,1,65),(3,2,0)");
  }

  @Test
  void onlyAdministratorsCanSeeDrafts() throws Exception {
    mvc.perform(get(URL))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    mvc.perform(get(URL).session(session("USER")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    mvc.perform(get("/api/v1/plants"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(2))
        .andExpect(jsonPath("$.items[?(@.plantId == 3)]").isEmpty());
  }

  @Test
  void draftTermsForEditing() throws Exception {
    db.update(
        "UPDATE plant SET capacity_kw=123.5, rec_weight=1.25, monthly_cost_krw=500,"
            + " discount_rate_pct=8, operation_start_date='2020-01-01',"
            + " operation_end_date='2040-01-01', target_initial_price_krw=13000 WHERE id=3");
    mvc.perform(get(URL).session(session("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].capacityKw").value(123.5))
        .andExpect(jsonPath("$.items[0].recWeight").value(1.25))
        .andExpect(jsonPath("$.items[0].monthlyOperatingCostKrw").value(500))
        .andExpect(jsonPath("$.items[0].discountRatePct").value(8.0))
        .andExpect(jsonPath("$.items[0].operationStartDate").value("2020-01-01"))
        .andExpect(jsonPath("$.items[0].operationEndDate").value("2040-01-01"))
        .andExpect(jsonPath("$.items[0].targetInitialPriceKrw").value(13000));
  }

  @Test
  void inventoryAndCurrentPriceOnlyOncePerPlant() throws Exception {
    mvc.perform(get(URL).session(session("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(20))
        .andExpect(jsonPath("$.totalElements").value(3))
        .andExpect(jsonPath("$.items.length()").value(3))
        .andExpect(jsonPath("$.issuedCount").value(2))
        .andExpect(jsonPath("$.draftCount").value(1))
        .andExpect(jsonPath("$.items[0].plantId").value(3))
        .andExpect(jsonPath("$.items[0].issued").value(false))
        .andExpect(jsonPath("$.items[0].status").value("DRAFT"))
        .andExpect(jsonPath("$.items[0].unitPriceKrw").value(nullValue()))
        .andExpect(jsonPath("$.items[0].availableUnits").value(nullValue()))
        .andExpect(jsonPath("$.items[0].totalUnits").value(nullValue()))
        .andExpect(jsonPath("$.items[1].availableUnits").value(0))
        .andExpect(jsonPath("$.items[1].status").value("ACTIVE"))
        .andExpect(jsonPath("$.items[2].issued").value(true))
        .andExpect(jsonPath("$.items[2].totalUnits").value(100))
        .andExpect(jsonPath("$.items[2].availableUnits").value(35))
        .andExpect(jsonPath("$.items[2].unitPriceKrw").value(10000))
        .andExpect(jsonPath("$.items[2].status").value("SUSPENDED"));
  }

  @Test
  void filtersBeforeCountingAndPaging() throws Exception {
    var admin = session("ADMIN");
    mvc.perform(get(URL).session(admin).param("keyword", " SOLar ").param("size", "1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.totalPages").value(2))
        .andExpect(jsonPath("$.hasNext").value(true))
        .andExpect(jsonPath("$.issuedCount").value(1))
        .andExpect(jsonPath("$.draftCount").value(1));
    mvc.perform(get(URL + "?keyword=solar&issuance=ISSUED").session(admin))
        .andExpect(jsonPath("$.items[0].name").value("Solar A"))
        .andExpect(jsonPath("$.draftCount").value(0))
        .andExpect(jsonPath("$.totalElements").value(1));
    mvc.perform(get(URL + "?issuance=DRAFT&page=1&size=1").session(admin))
        .andExpect(jsonPath("$.items").isEmpty())
        .andExpect(jsonPath("$.issuedCount").value(0))
        .andExpect(jsonPath("$.draftCount").value(1))
        .andExpect(jsonPath("$.hasNext").value(false));
    mvc.perform(get(URL).session(admin).param("keyword", "%"))
        .andExpect(jsonPath("$.totalElements").value(0))
        .andExpect(jsonPath("$.totalPages").value(0));
  }

  @Test
  void publicReadsReflectAdminChangesWithoutANewPrice() throws Exception {
    mvc.perform(get("/api/v1/plants?keyword=Solar"))
        .andExpect(jsonPath("$.items[0].status").value("SUSPENDED"));
    mvc.perform(get("/api/v1/plants/1"))
        .andExpect(jsonPath("$.status").value("SUSPENDED"))
        .andExpect(jsonPath("$.buyable").value(false))
        .andExpect(jsonPath("$.redeemable").value(true));
    db.update("UPDATE plant SET admin_trading_status='ACTIVE' WHERE id=1");
    db.update(
        "UPDATE plant_price SET trading_status='SUSPENDED' WHERE plant_id=1 AND version='v2'");
    sqlSession.clearCache();
    mvc.perform(get("/api/v1/plants/1"))
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(jsonPath("$.buyable").value(true));
    db.update("UPDATE plant_price SET trading_status='CLOSED' WHERE plant_id=1 AND version='v2'");
    sqlSession.clearCache();
    mvc.perform(get("/api/v1/plants/1"))
        .andExpect(jsonPath("$.status").value("CLOSED"))
        .andExpect(jsonPath("$.buyable").value(false))
        .andExpect(jsonPath("$.redeemable").value(false));
  }

  @Test
  void invalidFilters() throws Exception {
    for (String query :
        new String[] {
          "page=-1",
          "size=0",
          "size=101",
          "size=foo",
          "issuance=UNKNOWN",
          "keyword=" + "A".repeat(256)
        }) {
      mvc.perform(get(URL + "?" + query).session(session("ADMIN")))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
  }
}

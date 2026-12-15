package com.sunnytech.api.portfolio;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunnytech.api.member.dto.MemberLoginResult;
import java.time.LocalDateTime;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:holdings;MODE=MySQL",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/trade-h2.sql,classpath:db/migration/V4__separate_admin_trading_status.sql,classpath:db/migration/V5__unique_unit_entry_event_account.sql,classpath:db/holdings-clock-h2.sql"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class HoldingIntegrationTest {
  private static final String PATH = "/api/v1/portfolio/holdings";
  private static final LocalDateTime NOW = LocalDateTime.of(2000, 1, 2, 0, 0);

  @Autowired private JdbcTemplate db;
  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;

  @Test
  void readsOnlyOwnedPositiveHoldingsAndValuesExpiredPrices() throws Exception {
    seedMember(1);
    seedMember(2);
    seedPlant(1, 9800, NOW);
    seedPlant(2, 9800, null);
    seedPlant(3, 9800, null);
    seedPlant(4, 9800, null);
    seedHolding(1, 1, 2, 20_000);
    seedHolding(1, 2, 2, 0);
    seedHolding(1, 3, 0, 0);
    seedHolding(2, 4, 1, 10_000);

    mvc.perform(get(PATH).session(session(1, "USER")))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(
            content()
                .json(
                    """
            {"items":[
              {"plantId":1,"plantName":"Plant 1","quantity":2,"averagePurchasePriceKrw":10000,
               "acquisitionCostKrw":20000,"currentUnitPriceKrw":9800,"marketValueKrw":19600,
               "unrealizedPnlKrw":-400,"returnPct":-2,"allocationPct":50,"priceVersion":"v1",
               "priceExpired":true,"priceValidUntilAt":"2000-01-02T09:00:00+09:00"},
              {"plantId":2,"plantName":"Plant 2","quantity":2,"averagePurchasePriceKrw":0,
               "acquisitionCostKrw":0,"currentUnitPriceKrw":9800,"marketValueKrw":19600,
               "unrealizedPnlKrw":19600,"returnPct":null,"allocationPct":50,"priceVersion":"v1",
               "priceExpired":false,"priceValidUntilAt":null}
            ]}
            """,
                    org.springframework.test.json.JsonCompareMode.STRICT));
  }

  @Test
  void retainsAnUnpricedHoldingWithoutInventingAValuation() throws Exception {
    seedMember(1);
    seedPlant(1, null, null);
    seedHolding(1, 1, 3, 10);

    mvc.perform(get(PATH).session(session(1, "USER")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].averagePurchasePriceKrw").value(3.33333333))
        .andExpect(jsonPath("$.items[0].marketValueKrw").isEmpty())
        .andExpect(jsonPath("$.items[0].allocationPct").isEmpty());
  }

  @Test
  void keepsTheLatestEffectivePriceUntilTheCurrentVersionStarts() throws Exception {
    seedMember(1);
    seedPlant(1, 9000, NOW);
    seedPlant(2, 9000, NOW);
    seedPlant(3, null, null);
    seedPrice(1, "v2", 10_000, NOW.minusHours(1), NOW);
    seedPrice(1, "v3", 20_000, NOW.plusSeconds(1), null);
    seedPrice(2, "v2", 20_000, NOW, null);
    seedPrice(3, "v2", 30_000, NOW.plusSeconds(1), null);
    setCurrentPrice(1, "v3");
    setCurrentPrice(2, "v2");
    setCurrentPrice(3, "v2");
    seedHolding(1, 1, 2, 20_000);
    seedHolding(1, 2, 2, 20_000);
    seedHolding(1, 3, 2, 20_000);

    mvc.perform(get(PATH).session(session(1, "USER")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].priceVersion").value("v2"))
        .andExpect(jsonPath("$.items[0].marketValueKrw").value(20_000))
        .andExpect(jsonPath("$.items[0].priceExpired").value(true))
        .andExpect(jsonPath("$.items[1].priceVersion").value("v2"))
        .andExpect(jsonPath("$.items[1].marketValueKrw").value(40_000))
        .andExpect(jsonPath("$.items[1].priceExpired").value(false))
        .andExpect(jsonPath("$.items[2].quantity").value(2))
        .andExpect(jsonPath("$.items[2].priceVersion").isEmpty())
        .andExpect(jsonPath("$.items[2].marketValueKrw").isEmpty())
        .andExpect(jsonPath("$.items[2].priceExpired").value(false));
  }

  @Test
  void returnsAnEmptyListAndAppliesRoleChecksToGetAndHead() throws Exception {
    seedMember(1);
    mvc.perform(get(PATH).session(session(1, "USER")))
        .andExpect(status().isOk())
        .andExpect(content().json("{\"items\":[]}"));
    mvc.perform(get(PATH))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    mvc.perform(get(PATH).session(session(1, "ADMIN"))).andExpect(status().isForbidden());
    mvc.perform(head(PATH).session(session(1, "ADMIN"))).andExpect(status().isForbidden());
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void readsTheCommittedHoldingAfterEachBuyAndRedemption() throws Exception {
    long memberId = 44;
    long plantId = 44;
    long tradingAccountId = 45;
    seedMember(memberId);
    seedPlant(plantId, 10_000, null);
    db.update("UPDATE account SET balance_krw = 20000 WHERE member_id = ?", memberId);
    db.update(
        """
        UPDATE plant SET issued_at = ?, total_issued_units = 10, operation_status = 'ACTIVE',
          operation_start_date = DATE '2000-01-01', operation_end_date = DATE '2999-12-31'
        WHERE id = ?
        """,
        NOW,
        plantId);
    db.update(
        "INSERT INTO account (id, plant_id, kind, initial_cash_krw, balance_krw) VALUES (?, ?, 'TRADING', 0, 0)",
        tradingAccountId,
        plantId);
    seedHolding(tradingAccountId, plantId, 10, 0);

    var owner = session(memberId, "USER");
    var csrf =
        json.readTree(
            mvc.perform(get("/api/v1/csrf").session(owner))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    String csrfHeader = csrf.path("headerName").asText();
    String csrfToken = csrf.path("token").asText();

    trade(owner, csrfHeader, csrfToken, plantId, "BUY", 2, "holdings-buy")
        .andExpect(status().isCreated());
    mvc.perform(get(PATH).session(owner))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].quantity").value(2))
        .andExpect(jsonPath("$.items[0].acquisitionCostKrw").value(20_000))
        .andExpect(jsonPath("$.items[0].marketValueKrw").value(20_000));

    trade(owner, csrfHeader, csrfToken, plantId, "REDEEM", 1, "holdings-partial")
        .andExpect(status().isCreated());
    mvc.perform(get(PATH).session(owner))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].quantity").value(1))
        .andExpect(jsonPath("$.items[0].acquisitionCostKrw").value(10_000))
        .andExpect(jsonPath("$.items[0].marketValueKrw").value(10_000));

    trade(owner, csrfHeader, csrfToken, plantId, "REDEEM", 1, "holdings-full")
        .andExpect(status().isCreated());
    mvc.perform(get(PATH).session(owner))
        .andExpect(status().isOk())
        .andExpect(content().json("{\"items\":[]}"));
  }

  private ResultActions trade(
      MockHttpSession session,
      String csrfHeader,
      String csrfToken,
      long plantId,
      String side,
      int quantity,
      String key)
      throws Exception {
    return mvc.perform(
        post("/api/v1/trades")
            .session(session)
            .header(csrfHeader, csrfToken)
            .header("Idempotency-Key", key)
            .contentType("application/json")
            .content(
                """
                {"plantId":%d,"side":"%s","quantity":%d,"priceVersion":"v1"}
                """
                    .formatted(plantId, side, quantity)));
  }

  private void seedMember(long memberId) {
    db.update(
        "INSERT INTO member (id, email, role, status) VALUES (?, ?, 'USER', 'ACTIVE')",
        memberId,
        memberId + "@example.test");
    db.update(
        "INSERT INTO account (id, member_id, kind, initial_cash_krw, balance_krw) VALUES (?, ?, 'USER', 0, 0)",
        memberId,
        memberId);
  }

  private void seedPlant(long plantId, Integer price, LocalDateTime validUntilAt) {
    db.update(
        "INSERT INTO plant (id, source_code, external_id, name) VALUES (?, 'test', ?, ?)",
        plantId,
        Long.toString(plantId),
        "Plant " + plantId);
    db.update(
        "INSERT INTO valuation (id, plant_id, valuation_status, analysis_status) VALUES (?, ?, 'SUCCESS', 'PENDING')",
        plantId,
        plantId);
    if (price != null) {
      seedPrice(plantId, "v1", price, LocalDateTime.of(2000, 1, 1, 0, 0), validUntilAt);
      setCurrentPrice(plantId, "v1");
    }
  }

  private void seedPrice(
      long plantId,
      String version,
      int price,
      LocalDateTime effectiveAt,
      LocalDateTime validUntilAt) {
    db.update(
        """
        INSERT INTO plant_price (plant_id, version, valuation_id, unit_price_krw, trading_status,
          change_reason, effective_at, valid_until_at)
        VALUES (?, ?, ?, ?, 'ACTIVE', 'TEST', ?, ?)
        """,
        plantId,
        version,
        plantId,
        price,
        effectiveAt,
        validUntilAt);
  }

  private void setCurrentPrice(long plantId, String version) {
    db.update("UPDATE plant SET current_version = ? WHERE id = ?", version, plantId);
  }

  private void seedHolding(long accountId, long plantId, long quantity, long acquisitionCost) {
    db.update(
        "INSERT INTO holding (account_id, plant_id, quantity, acquisition_cost_krw) VALUES (?, ?, ?, ?)",
        accountId,
        plantId,
        quantity,
        acquisitionCost);
  }

  private static MockHttpSession session(long memberId, String role) {
    var session = new MockHttpSession();
    var authentication =
        UsernamePasswordAuthenticationToken.authenticated(
            new MemberLoginResult(memberId, memberId + "@example.test", role),
            null,
            AuthorityUtils.createAuthorityList("ROLE_" + role));
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(authentication));
    return session;
  }
}

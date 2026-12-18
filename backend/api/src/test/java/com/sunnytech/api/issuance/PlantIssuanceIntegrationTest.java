package com.sunnytech.api.issuance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:issuance;MODE=MySQL",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/issuance-h2.sql,classpath:db/migration/V3__plant_price_status_change_reason.sql,classpath:db/migration/V4__separate_admin_trading_status.sql"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
class PlantIssuanceIntegrationTest {
  private static final String PATH = "/api/v1/admin/plants/{plantId}/issuance";

  @Autowired private JdbcTemplate db;
  @Autowired private MockMvc mvc;

  @Test
  void changesTradingStatusOfNewlyIssuedPlantWithoutReplacingItsPrice() throws Exception {
    seed(101, 30L, 100L);
    mvc.perform(authenticatedPost(101, "ADMIN"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(jsonPath("$.priceVersion").value("v1"));
    var initialPrice = db.queryForMap("SELECT * FROM plant_price WHERE plant_id=101");

    assertThat(
            scalar(
                "SELECT COUNT(*) FROM plant_price WHERE plant_id=101"
                    + " AND valid_until_at=TIMESTAMPADD(HOUR,24,effective_at)"))
        .isEqualTo(1);

    String statusPath = "/api/v1/admin/plants/{plantId}/trading-status";
    mvc.perform(
            authenticate(patch(statusPath, 101), "ADMIN")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"SUSPENDED\",\"reason\":\"운영 점검\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.previousStatus").value("ACTIVE"))
        .andExpect(jsonPath("$.status").value("SUSPENDED"))
        .andExpect(jsonPath("$.priceVersion").value("v1"))
        .andExpect(jsonPath("$.buyable").value(false))
        .andExpect(jsonPath("$.redeemable").value(true));
    mvc.perform(
            authenticate(patch(statusPath, 101), "ADMIN")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ACTIVE\",\"reason\":\"점검 완료\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.previousStatus").value("SUSPENDED"))
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(jsonPath("$.priceVersion").value("v1"))
        .andExpect(jsonPath("$.buyable").value(true))
        .andExpect(jsonPath("$.redeemable").value(true));

    assertThat(db.queryForMap("SELECT * FROM plant_price WHERE plant_id=101"))
        .isEqualTo(initialPrice);
    assertThat(
            scalar(
                "SELECT COUNT(*) FROM plant_trading_status_history WHERE plant_id=101 AND price_version='v1'"))
        .isEqualTo(2);
    assertThat(scalar("SELECT balance_krw FROM account WHERE plant_id=101 AND kind='TRADING'"))
        .isEqualTo(9);
    assertThat(scalar("SELECT quantity FROM holding WHERE plant_id=101")).isEqualTo(3);
  }

  @Test
  void issuesWholeUnitsAndFundsTheTradingAccount() throws Exception {
    seed(1, 30L, 100L);
    mvc.perform(authenticatedPost(1, "ADMIN"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.plantId").value(1))
        .andExpect(jsonPath("$.estimatedPlantValueKrw").value(100))
        .andExpect(jsonPath("$.totalIssuedUnits").value(3))
        .andExpect(jsonPath("$.availableUnits").value(3))
        .andExpect(jsonPath("$.initialUnitPriceKrw").value(33))
        .andExpect(jsonPath("$.initialRedemptionReserveKrw").value(9))
        .andExpect(jsonPath("$.priceVersion").value("v1"))
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(jsonPath("$.tradingAccountId").isNumber())
        .andExpect(jsonPath("$.businessAccountId").isNumber())
        .andExpect(jsonPath("$.issuedAt").isString());

    assertThat(scalar("SELECT balance_krw FROM account WHERE plant_id=1 AND kind='TRADING'"))
        .isEqualTo(9);
    assertThat(scalar("SELECT balance_krw FROM account WHERE plant_id=1 AND kind='BUSINESS'"))
        .isZero();
    assertThat(scalar("SELECT quantity FROM holding WHERE plant_id=1")).isEqualTo(3);
    assertThat(scalar("SELECT SUM(delta_units) FROM unit_entry WHERE plant_id=1")).isEqualTo(3);
    assertThat(
            scalar(
                "SELECT SUM(delta_krw) FROM cash_entry c JOIN account a ON a.id=c.account_id WHERE a.plant_id=1"))
        .isEqualTo(9);
    assertThat(
            scalar(
                "SELECT COUNT(*) FROM plant WHERE id=1 AND current_version='v1' AND operation_status='ACTIVE'"))
        .isOne();
  }

  @Test
  void savesOneUnitDividendAfterRoundingEachMonthAndClampingLosses() throws Exception {
    seed(21, 30L, 100L);
    db.update("UPDATE plant SET rec_weight=1.5, monthly_cost_krw=4 WHERE id=21");
    db.update(
        "UPDATE forecast_month SET generation_kwh=2, smp_price_krw_per_kwh=4, rec_price_krw=1000"
            + " WHERE forecast_id=21 AND target_month > DATE '2026-01-01'");

    mvc.perform(authenticatedPost(21, "ADMIN")).andExpect(status().isCreated());

    // January pays zero. The other eleven months pay floor((8 + 3 - 4) / 3) each.
    assertThat(scalar("SELECT annual_dividend_per_unit_krw FROM valuation WHERE id=21"))
        .isEqualTo(22);
  }

  @Test
  void enforcesAuthenticationAndAdministratorRole() throws Exception {
    mvc.perform(post(PATH, 10)).andExpect(status().isUnauthorized());
    mvc.perform(authenticatedPost(10, "USER"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
  }

  @Test
  void rejectsMissingForecastAndZeroUnits() throws Exception {
    seed(3, 30L, null);
    seed(4, 30L, 29L);
    mvc.perform(authenticatedPost(999, "ADMIN"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("PLANT_NOT_FOUND"));
    mvc.perform(authenticatedPost(3, "ADMIN"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VALUATION_UNAVAILABLE"));
    mvc.perform(authenticatedPost(4, "ADMIN"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("INVALID_PLANT_VALUE"));
    assertThat(scalar("SELECT COUNT(*) FROM account WHERE plant_id IN (3, 4)")).isZero();
  }

  @Test
  void rejectsForecastGapsAndChangedDiscountRate() throws Exception {
    seed(7, 30L, 100L);
    seed(8, 30L, 100L);
    db.update(
        "UPDATE forecast_month SET target_month=DATE '2027-01-01'"
            + " WHERE forecast_id=7 AND target_month=DATE '2026-01-01'");
    db.update("UPDATE plant SET discount_rate_pct=6 WHERE id=8");
    for (long plantId : List.of(7L, 8L)) {
      mvc.perform(authenticatedPost(plantId, "ADMIN"))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("VALUATION_UNAVAILABLE"));
    }
  }

  @Test
  void rejectsCompleteOneMonthForecast() throws Exception {
    seed(11, 30L, 100L);
    db.update("UPDATE forecast SET horizon_months=1 WHERE id=11");
    db.update(
        "DELETE FROM forecast_month WHERE forecast_id=11 AND target_month > DATE '2026-01-01'");

    mvc.perform(authenticatedPost(11, "ADMIN"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VALUATION_UNAVAILABLE"));
    assertThat(scalar("SELECT COUNT(*) FROM account WHERE plant_id=11")).isZero();
  }

  @Test
  void rejectsForecastWhoseDeclaredStartIsNotAMonthBoundary() throws Exception {
    seed(12, 30L, 100L);
    db.update("UPDATE forecast SET start_month=DATE '2026-01-15' WHERE id=12");
    db.update(
        "UPDATE forecast_month SET target_month=DATE '2027-01-01'"
            + " WHERE forecast_id=12 AND target_month=DATE '2026-01-01'");

    mvc.perform(authenticatedPost(12, "ADMIN"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VALUATION_UNAVAILABLE"));
    assertThat(scalar("SELECT COUNT(*) FROM account WHERE plant_id=12")).isZero();
  }

  @Test
  void omitsFundingWhenReserveRoundsToZero() throws Exception {
    seed(9, 1L, 9L);
    mvc.perform(authenticatedPost(9, "ADMIN"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.initialRedemptionReserveKrw").value(0));
    assertThat(
            scalar(
                """
        SELECT COUNT(*) FROM ledger_event l JOIN account a ON a.id=l.funded_account_id
        WHERE a.plant_id=9 AND l.kind='TRADING_FUNDING' AND a.balance_krw=0
        """))
        .isZero();
    assertThat(
            scalar(
                """
        SELECT COUNT(*) FROM cash_entry c JOIN account a ON a.id=c.account_id WHERE a.plant_id=9
        """))
        .isZero();
  }

  @Test
  void rollsBackAccountsAndLedgerWhenPriceInsertFails() throws Exception {
    seed(5, 30L, 100L);
    db.update(
        """
        INSERT INTO plant_price (plant_id, version, valuation_id, unit_price_krw,
                                 trading_status, change_reason, effective_at)
        VALUES (5, 'v1', 5, 1, 'ACTIVE', 'TEST', CURRENT_TIMESTAMP)
        """);
    assertThatThrownBy(() -> mvc.perform(authenticatedPost(5, "ADMIN")))
        .hasRootCauseInstanceOf(java.sql.SQLException.class);
    assertThat(scalar("SELECT COUNT(*) FROM account WHERE plant_id=5")).isZero();
    assertThat(scalar("SELECT COUNT(*) FROM ledger_event WHERE issued_plant_id=5")).isZero();
    assertThat(scalar("SELECT COUNT(*) FROM plant WHERE id=5 AND issued_at IS NOT NULL")).isZero();
  }

  @Test
  void concurrentIssuanceCreatesOneSetOfEntries() throws Exception {
    seed(6, 30L, 100L);
    var gate = new CountDownLatch(1);
    var executor = Executors.newFixedThreadPool(2);
    try {
      var first = executor.submit(() -> issueAfterRelease(6, gate));
      var second = executor.submit(() -> issueAfterRelease(6, gate));
      gate.countDown();
      assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
          .containsExactlyInAnyOrder(201, 409);
    } finally {
      executor.shutdownNow();
    }
    mvc.perform(authenticatedPost(6, "ADMIN"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ALREADY_ISSUED"));
    assertThat(scalar("SELECT COUNT(*) FROM account WHERE plant_id=6")).isEqualTo(2);
    assertThat(scalar("SELECT COUNT(*) FROM ledger_event WHERE issued_plant_id=6")).isOne();
    assertThat(
            scalar(
                """
        SELECT COUNT(*) FROM ledger_event l JOIN account a ON a.id=l.funded_account_id
        WHERE a.plant_id=6 AND l.kind='TRADING_FUNDING'
        """))
        .isOne();
  }

  private int issueAfterRelease(long plantId, CountDownLatch gate) throws Exception {
    gate.await();
    return mvc.perform(authenticatedPost(plantId, "ADMIN")).andReturn().getResponse().getStatus();
  }

  private void seed(long id, long target, Long value) {
    db.update(
        """
        INSERT INTO plant (id, source_code, external_id, name, target_initial_price_krw,
                           discount_rate_pct, operation_start_date, operation_end_date)
        VALUES (?, 'TEST', ?, 'test plant', ?, 5, DATE '2024-01-01', DATE '2044-01-01')
        """,
        id,
        Long.toString(id),
        target);
    if (value == null) {
      return;
    }
    db.update(
        """
        INSERT INTO forecast (id, plant_id, as_of, data_as_of, start_month, horizon_months,
                              model_version, input_hash, inputs_json, assumptions_json)
        VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, DATE '2026-01-01',
                12, 'test', ?, '{}', '{}')
        """,
        id,
        id,
        Long.toString(id));
    for (int month = 1; month <= 12; month++) {
      db.update(
          "INSERT INTO forecast_month VALUES (?, ?, 1, 1, 1)", id, LocalDate.of(2026, month, 1));
    }
    db.update(
        """
        INSERT INTO valuation (id, plant_id, forecast_id, estimated_plant_value_krw,
                               discount_rate_pct, valuation_status, analysis_status, valued_at)
        VALUES (?, ?, ?, ?, 5, 'SUCCESS', 'PENDING', CURRENT_TIMESTAMP)
        """,
        id,
        id,
        id,
        value);
  }

  private long scalar(String query) {
    return db.queryForObject(query, Long.class);
  }

  private static MockHttpServletRequestBuilder authenticatedPost(long plantId, String role) {
    return authenticate(post(PATH, plantId), role);
  }

  private static MockHttpServletRequestBuilder authenticate(
      MockHttpServletRequestBuilder builder, String role) {
    var session = new MockHttpSession();
    var auth =
        UsernamePasswordAuthenticationToken.authenticated(
            "admin", null, AuthorityUtils.createAuthorityList("ROLE_" + role));
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(auth));
    var request = new MockHttpServletRequest();
    request.setSession(session);
    var tokens = new HttpSessionCsrfTokenRepository();
    var token = tokens.generateToken(request);
    tokens.saveToken(token, request, new MockHttpServletResponse());
    new XorCsrfTokenRequestAttributeHandler()
        .handle(request, new MockHttpServletResponse(), () -> token);
    var masked = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
    return builder.session(session).header(masked.getHeaderName(), masked.getToken());
  }
}

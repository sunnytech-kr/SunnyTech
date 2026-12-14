package com.sunnytech.api.portfolio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunnytech.api.member.dto.MemberLoginResult;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:portfolio-summary;MODE=MySQL",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/trade-h2.sql"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class PortfolioSummaryIntegrationTest {
  private static final String PATH = "/api/v1/portfolio";

  @Autowired private JdbcTemplate db;
  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;

  @Test
  void combinesCurrentHoldingsWithSeparateRealizedPnlAndPaidDividends() throws Exception {
    seedAccount(1, 10_000_000, 9_981_500);
    seedAccount(2, 20, 20);
    seedPlant(1);
    seedPlant(2);
    seedPrice(1, "active", 9_800, "2000-01-01 00:00:00", "2000-02-01 00:00:00");
    seedPrice(1, "future", 99_999, "2999-01-01 00:00:00", null);
    seedPrice(2, "closed", 10_000, "2000-01-01 00:00:00", null);
    db.update("UPDATE plant SET current_version='future' WHERE id=1");
    db.update("UPDATE plant SET current_version='closed' WHERE id=2");
    db.update(
        "INSERT INTO holding(account_id, plant_id, quantity, acquisition_cost_krw) VALUES (1,1,2,20000), (1,2,0,0), (2,2,9,90000)");
    seedDividend(1, 2, 1, "PAID", 1_000, 1_000);
    seedDividend(2, 1, 1, "PAID", 200, 200);
    seedDividend(3, 1, 2, "PAID", 500, 500);
    seedDividend(4, 1, 1, "PENDING", 500, 0);
    db.update(
        """
        INSERT INTO trade(member_id, account_id, plant_id, price_version, trade_seq,
         idempotency_key,request_hash,side,quantity,unit_price_krw,amount_krw,
         acquisition_cost_krw,realized_pnl_krw,remaining_cash_krw,holding_quantity,executed_at)
        VALUES (1,1,2,'closed',1,'redeem',?,'REDEEM',1,10000,10000,9700,300,9981500,0,UTC_TIMESTAMP(6)),
               (2,2,2,'closed',2,'other',?,'REDEEM',1,10000,10000,9000,1000,20,0,UTC_TIMESTAMP(6))
        """,
        "a".repeat(64),
        "b".repeat(64));

    var response =
        mvc.perform(get(PATH).session(session(1, "USER")))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.memberId").value(1))
            .andExpect(jsonPath("$.availableCashKrw").value(9_981_500))
            .andExpect(jsonPath("$.initialCashKrw").value(10_000_000))
            .andExpect(jsonPath("$.totalHoldingValueKrw").value(19_600))
            .andExpect(jsonPath("$.totalAssetsKrw").value(10_001_100))
            .andExpect(jsonPath("$.paidDividendsKrw").value(1_200))
            .andExpect(jsonPath("$.realizedPnlKrw").value(300))
            .andExpect(jsonPath("$.unrealizedPnlKrw").value(-400))
            .andExpect(jsonPath("$.totalPnlKrw").value(1_100))
            .andExpect(jsonPath("$.totalReturnPct").value(0.011))
            .andReturn()
            .getResponse();
    assertThat(
            OffsetDateTime.parse(
                    json.readTree(response.getContentAsByteArray()).get("valuedAt").asText())
                .getOffset())
        .isEqualTo(ZoneOffset.ofHours(9));
  }

  @Test
  void valuesEmptyPortfolioAtZeroAndLeavesZeroCapitalReturnUndefined() throws Exception {
    seedAccount(1, 0, 20);
    mvc.perform(get(PATH).session(session(1, "USER")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalHoldingValueKrw").value(0))
        .andExpect(jsonPath("$.totalAssetsKrw").value(20))
        .andExpect(jsonPath("$.totalPnlKrw").value(0))
        .andExpect(jsonPath("$.totalReturnPct").value(org.hamcrest.Matchers.nullValue()));
  }

  @Test
  void leavesTotalsUndefinedWhenAPositiveHoldingHasNoEffectivePrice() throws Exception {
    seedAccount(1, 0, 20);
    seedPlant(1);
    db.update(
        "INSERT INTO holding(account_id, plant_id, quantity, acquisition_cost_krw) VALUES (1,1,1,100)");
    mvc.perform(get(PATH).session(session(1, "USER")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.availableCashKrw").value(20))
        .andExpect(jsonPath("$.totalHoldingValueKrw").value(org.hamcrest.Matchers.nullValue()))
        .andExpect(jsonPath("$.totalAssetsKrw").value(org.hamcrest.Matchers.nullValue()))
        .andExpect(jsonPath("$.totalPnlKrw").value(org.hamcrest.Matchers.nullValue()));
  }

  @Test
  void restrictsReadsToUserSessionsAndReportsMissingAccount() throws Exception {
    mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    mvc.perform(get(PATH).session(session(1, "ADMIN"))).andExpect(status().isForbidden());
    mvc.perform(head(PATH).session(session(1, "ADMIN"))).andExpect(status().isForbidden());
    mvc.perform(get(PATH).session(session(1, "USER")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_FOUND"));
  }

  private void seedAccount(long id, long initial, long balance) {
    db.update(
        "INSERT INTO member(id,email,role,status) VALUES (?,?,'USER','ACTIVE')",
        id,
        "user" + id + "@example.test");
    db.update(
        "INSERT INTO account(id,member_id,kind,initial_cash_krw,balance_krw) VALUES (?,?,'USER',?,?)",
        id,
        id,
        initial,
        balance);
  }

  private void seedPlant(long id) {
    db.update(
        "INSERT INTO plant(id,source_code,external_id,name) VALUES (?,'test',?,'Test plant')",
        id,
        Long.toString(id));
    db.update(
        "INSERT INTO valuation(id,plant_id,valuation_status,analysis_status) VALUES (?,?,'SUCCESS','PENDING')",
        id,
        id);
  }

  private void seedPrice(long plant, String version, long amount, String starts, String ends) {
    db.update(
        "INSERT INTO plant_price(plant_id,version,valuation_id,unit_price_krw,trading_status,change_reason,effective_at,valid_until_at) VALUES (?,?,?,?,'ACTIVE','test',?,?)",
        plant,
        version,
        plant,
        amount,
        starts,
        ends);
  }

  private void seedDividend(int id, int plant, int account, String state, long planned, long paid) {
    db.update(
        "INSERT INTO settlement(id,plant_id,settlement_month,period_start_at,period_end_at,settlement_duration_seconds,status) VALUES (?,?,DATEADD(MONTH,?,DATE '2026-01-01'), TIMESTAMP '2026-01-01 00:00:00',TIMESTAMP '2026-02-01 00:00:00',1,'READY')",
        id,
        plant,
        id);
    db.update(
        "INSERT INTO dividend(settlement_id,account_id,holding_unit_seconds,allocated_smp_revenue_krw,allocated_rec_revenue_krw,allocated_operating_cost_krw,allocated_pnl_krw,scheduled_amount_krw,paid_amount_krw,status) VALUES (?,?,1,0,0,0,0,?,?,?)",
        id,
        account,
        planned,
        paid,
        state);
  }

  private static MockHttpSession session(long member, String role) {
    var session = new MockHttpSession();
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(
            UsernamePasswordAuthenticationToken.authenticated(
                new MemberLoginResult(member, "test@example.test", role),
                null,
                AuthorityUtils.createAuthorityList("ROLE_" + role))));
    return session;
  }
}

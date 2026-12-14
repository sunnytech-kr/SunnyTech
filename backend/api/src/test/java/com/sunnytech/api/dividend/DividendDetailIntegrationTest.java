package com.sunnytech.api.dividend;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sunnytech.api.member.dto.MemberLoginResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
      "spring.datasource.url=jdbc:h2:mem:dividend-detail;MODE=MySQL",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/trade-h2.sql,classpath:db/migration/V7__dividend_payout_basis.sql"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class DividendDetailIntegrationTest {
  private static final String PATH = "/api/v1/dividends/";
  @Autowired private JdbcTemplate db;
  @Autowired private MockMvc mvc;

  @BeforeEach
  void seed() {
    db.update("INSERT INTO member(id,email,role,status) VALUES (1,'owner@test','USER','ACTIVE')");
    db.update(
        "INSERT INTO account(id,member_id,kind,initial_cash_krw,balance_krw) VALUES (5,1,'USER',0,0)");
    db.update("INSERT INTO plant(id,source_code,external_id,name) VALUES (2,'test','p','plant')");
    db.update(
        """
        INSERT INTO settlement(id,plant_id,settlement_month,period_start_at,period_end_at,
          settlement_duration_seconds,generation_kwh,smp_revenue_krw,rec_revenue_krw,operating_cost_krw,
          distributable_income_krw,total_issued_units,allocation_factor,status,snapshot_fixed_at)
        VALUES (3,2,'2026-11-01','2026-10-31 15:00:00','2026-11-30 15:00:00',2592000,
          50.125,300,200,100,400,100,1,'PROCESSING','2026-11-30 15:00:00')
        """);
    db.update(
        """
        INSERT INTO dividend(id,settlement_id,account_id,holding_unit_seconds,allocated_smp_revenue_krw,
          allocated_rec_revenue_krw,allocated_operating_cost_krw,allocated_pnl_krw,scheduled_amount_krw,
          paid_amount_krw,status,paid_at)
        VALUES (4,3,5,2592000,3.125,2.25,1,4.375,4,4,'PAID','2026-11-30 15:30:00')
        """);
  }

  @Test
  void readsFixedCalculationAndPaidAmountEvenWhileOtherPaymentsArePending() throws Exception {
    mvc.perform(get(PATH + "4").session(session(1, "USER")))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.dividendId").value(4))
        .andExpect(jsonPath("$.plantId").value(2))
        .andExpect(jsonPath("$.settlementId").value(3))
        .andExpect(jsonPath("$.settlementMonth").value("2026-11"))
        .andExpect(jsonPath("$.generationKwh").value(50.125))
        .andExpect(jsonPath("$.smpRevenueKrw").value(300))
        .andExpect(jsonPath("$.recRevenueKrw").value(200))
        .andExpect(jsonPath("$.operatingCostKrw").value(100))
        .andExpect(jsonPath("$.distributableIncomeKrw").value(400))
        .andExpect(jsonPath("$.totalIssuedUnits").value(100))
        .andExpect(jsonPath("$.scheduledAmountKrw").value(4))
        .andExpect(jsonPath("$.paidAmountKrw").value(4))
        .andExpect(jsonPath("$.status").value("PAID"))
        .andExpect(jsonPath("$.paidAt").value("2026-12-01T00:30:00+09:00"))
        .andExpect(jsonPath("$.periodStartAt").value("2026-11-01T00:00:00+09:00"))
        .andExpect(jsonPath("$.periodEndAt").value("2026-12-01T00:00:00+09:00"))
        .andExpect(jsonPath("$.settlementDurationSeconds").value(2592000))
        .andExpect(jsonPath("$.holdingUnitSeconds").value(2592000))
        .andExpect(jsonPath("$.allocatedSmpRevenueKrw").value(3.125))
        .andExpect(jsonPath("$.allocatedRecRevenueKrw").value(2.25))
        .andExpect(jsonPath("$.allocatedOperatingCostKrw").value(1))
        .andExpect(jsonPath("$.allocatedPnlKrw").value(4.375))
        .andExpect(jsonPath("$.allocationFactor").value(1))
        .andExpect(jsonPath("$.rawPnlNumerator").value(nullValue()))
        .andExpect(jsonPath("$.rawPnlDenominator").value(nullValue()))
        .andExpect(jsonPath("$.payoutNumerator").value(nullValue()))
        .andExpect(jsonPath("$.payoutDenominator").value(nullValue()))
        .andExpect(jsonPath("$.accountingAdjustmentKrw").value(nullValue()));
  }

  @Test
  void returnsLargestExactJsonInteger() throws Exception {
    db.update("UPDATE dividend SET holding_unit_seconds=9007199254740991");
    mvc.perform(get(PATH + "4").session(session(1, "USER")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.holdingUnitSeconds").value(9007199254740991L));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "UPDATE dividend SET holding_unit_seconds=9007199254740992",
        "UPDATE dividend SET paid_amount_krw=9007199254740992",
        "UPDATE settlement SET generation_kwh=NULL",
        "UPDATE settlement SET allocation_factor=NULL",
        "UPDATE settlement SET total_issued_units=NULL",
        "UPDATE settlement SET rec_revenue_krw=-1"
      })
  void flagsUnsafeOrIncompleteHistoricalSnapshot(String update) throws Exception {
    db.update(update);
    mvc.perform(get(PATH + "4").session(session(1, "USER")))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("DIVIDEND_DATA_INTEGRITY_ERROR"));
  }

  @Test
  void hidesActualPaymentUntilPaid() throws Exception {
    db.update("UPDATE dividend SET status='PENDING',paid_amount_krw=0,paid_at=NULL");
    mvc.perform(get(PATH + "4").session(session(1, "USER")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.scheduledAmountKrw").value(4))
        .andExpect(jsonPath("$.paidAmountKrw").value(nullValue()))
        .andExpect(jsonPath("$.paidAt").value(nullValue()));
  }

  @Test
  void hidesUnfixedUnknownAndForeignDividends() throws Exception {
    mvc.perform(get(PATH + "4").session(session(2, "USER")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("DIVIDEND_NOT_FOUND"));
    mvc.perform(get(PATH + "9").session(session(1, "USER")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("DIVIDEND_NOT_FOUND"));
    db.update("UPDATE settlement SET snapshot_fixed_at=NULL");
    mvc.perform(get(PATH + "4").session(session(1, "USER")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("DIVIDEND_NOT_FOUND"));
  }

  @Test
  void rejectsUnauthorizedForbiddenAndMalformedRequests() throws Exception {
    mvc.perform(get(PATH + "4")).andExpect(status().isUnauthorized());
    mvc.perform(get(PATH + "4").session(session(1, "ADMIN"))).andExpect(status().isForbidden());
    mvc.perform(head(PATH + "4").session(session(1, "ADMIN"))).andExpect(status().isForbidden());
    for (var id : new String[] {"abc", "0", "9007199254740992"}) {
      mvc.perform(get(PATH + id).session(session(1, "USER")))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
  }

  private MockHttpSession session(long member, String role) {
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

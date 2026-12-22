package com.sunnytech.api.reconciliation;

import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sunnytech.api.member.dto.MemberLoginResult;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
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
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:reconciliation;MODE=MySQL",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/trade-h2.sql"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class ReconciliationIntegrationTest {
  private static final String PATH = "/api/v1/admin/reconciliation";
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired SqlSessionTemplate mybatis;

  @Test
  void adminReadsConsistentIssuanceBalances() throws Exception {
    issuedPlant();
    readAudit()
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.status").value("PASS"))
        .andExpect(jsonPath("$.checkedAt").value(endsWith("+09:00")))
        .andExpect(jsonPath("$.checks.length()").value(12))
        .andExpect(jsonPath("$.checks.eventMismatchCount").value(0));
  }

  @Test
  void detectsDifferentCashHoldingsAndPayoutTotals() throws Exception {
    issuedPlant();
    db.update("UPDATE account SET balance_krw=40 WHERE id=1");
    db.update("UPDATE holding SET quantity=1");
    db.update(
        """
     INSERT INTO settlement(id,plant_id,settlement_month,period_start_at,period_end_at,settlement_duration_seconds,snapshot_fixed_at,total_issued_units,
       platform_unit_seconds,platform_allocated_pnl_krw,operating_pnl_krw,distributable_income_krw,platform_amount_krw,rounding_remainder_krw,status)
     VALUES (1,1,DATE '2026-11-01',TIMESTAMP '2026-11-01 00:00:00',TIMESTAMP '2026-12-01 00:00:00',3600,
       CURRENT_TIMESTAMP,2,0,0,10,10,0,0,'COMPLETED')
     """);
    db.update(
        "INSERT INTO dividend(settlement_id,account_id,holding_unit_seconds,allocated_smp_revenue_krw,allocated_rec_revenue_krw,allocated_operating_cost_krw,allocated_pnl_krw,scheduled_amount_krw,status) VALUES(1,1,0,0,0,0,0,3,'PENDING')");
    mvc.perform(
            get(PATH)
                .session(session("ADMIN"))
                .param("plantId", "1")
                .param("settlementMonth", "2026-11"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("FAIL"))
        .andExpect(jsonPath("$.checks.accountLedgerMismatchCount").value(1))
        .andExpect(jsonPath("$.checks.cashConservationMismatchCount").value(1))
        .andExpect(jsonPath("$.checks.unitLedgerMismatchCount").value(1))
        .andExpect(jsonPath("$.checks.shareSupplyMismatchCount").value(1))
        .andExpect(jsonPath("$.checks.eventMismatchCount").value(1))
        .andExpect(jsonPath("$.checks.allocatedPnlMismatchCount").value(1))
        .andExpect(jsonPath("$.checks.unitSecondsMismatchCount").value(1))
        .andExpect(jsonPath("$.checks.dividendAmountMismatchCount").value(1))
        .andExpect(jsonPath("$.checks.completedSettlementUnpaidCount").value(1));
    mvc.perform(
            get(PATH)
                .session(session("ADMIN"))
                .param("plantId", "1")
                .param("settlementMonth", "2026-10"))
        .andExpect(jsonPath("$.checks.completedSettlementUnpaidCount").value(0))
        .andExpect(jsonPath("$.checks.eventMismatchCount").value(0));
  }

  @Test
  void refusesUnauthorizedReadsAndInvalidFilters() throws Exception {
    mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    mvc.perform(get(PATH).session(session("USER"))).andExpect(status().isForbidden());
    mvc.perform(head(PATH).session(session("USER"))).andExpect(status().isForbidden());
    mvc.perform(get(PATH).session(session("ADMIN")).param("plantId", "0"))
        .andExpect(status().isBadRequest());
    mvc.perform(get(PATH).session(session("ADMIN")).param("settlementMonth", "2026-13"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void detectsMissingFundingEvenWhenBalanceAndLedgerAreBothZero() throws Exception {
    issuedPlant();
    db.update("DELETE FROM cash_entry WHERE event_id=2");
    db.update("DELETE FROM ledger_event WHERE id=2");
    db.update("UPDATE account SET balance_krw=0 WHERE id=1");
    readAudit()
        .andExpect(jsonPath("$.checks.accountLedgerMismatchCount").value(0))
        .andExpect(jsonPath("$.checks.eventMismatchCount").value(1))
        .andExpect(jsonPath("$.checks.cashConservationMismatchCount").value(1));
  }

  @Test
  void acceptsZeroReserveWithOrWithoutLegacyEmptyEvent() throws Exception {
    issuedPlant();
    db.update("DELETE FROM cash_entry WHERE event_id=2");
    db.update("UPDATE account SET initial_cash_krw=0,balance_krw=0");
    db.update("UPDATE plant_price SET unit_price_krw=4 WHERE version='v1'");
    readAudit().andExpect(jsonPath("$.status").value("PASS"));
    db.update("DELETE FROM ledger_event WHERE id=2");
    readAudit().andExpect(jsonPath("$.status").value("PASS"));
  }

  @Test
  void detectsCorruptClosingSnapshotsWithCorrectDeltasAndBalances() throws Exception {
    issuedPlant();
    db.update("UPDATE cash_entry SET balance_after_krw=49 WHERE event_id=2");
    db.update("UPDATE unit_entry SET quantity_after=1 WHERE event_id=1");
    readAudit()
        .andExpect(jsonPath("$.checks.accountLedgerMismatchCount").value(1))
        .andExpect(jsonPath("$.checks.unitLedgerMismatchCount").value(1))
        .andExpect(jsonPath("$.checks.cashConservationMismatchCount").value(0));
  }

  @Test
  void usesOriginalIssuePriceEvenWhenFundingAndAccountAgree() throws Exception {
    issuedPlant();
    db.update(
        """
        INSERT INTO plant_price(plant_id,version,valuation_id,unit_price_krw,trading_status,change_reason,effective_at)
        VALUES (1,'v2',1,200,'ACTIVE','REVALUATION',CURRENT_TIMESTAMP)
        """);
    db.update("UPDATE plant SET current_version='v2' WHERE id=1");
    readAudit().andExpect(jsonPath("$.status").value("PASS"));
    db.update("UPDATE account SET initial_cash_krw=40,balance_krw=40 WHERE id=1");
    db.update("UPDATE cash_entry SET delta_krw=40,balance_after_krw=40 WHERE event_id=2");
    readAudit()
        .andExpect(jsonPath("$.checks.accountLedgerMismatchCount").value(0))
        .andExpect(jsonPath("$.checks.eventMismatchCount").value(1))
        .andExpect(jsonPath("$.checks.cashConservationMismatchCount").value(1));
  }

  @Test
  void checksIndividualDividendComponentsAndBothPaymentTimestampStates() throws Exception {
    issuedPlant();
    db.update(
        """
        INSERT INTO settlement(id,plant_id,settlement_month,period_start_at,period_end_at,
          settlement_duration_seconds,snapshot_fixed_at,total_issued_units,platform_unit_seconds,
          platform_allocated_pnl_krw,operating_pnl_krw,distributable_income_krw,platform_amount_krw,rounding_remainder_krw,status)
        VALUES(1,1,DATE '2026-11-01',TIMESTAMP '2026-11-01 00:00:00',TIMESTAMP '2026-11-01 01:00:00',
          3600,CURRENT_TIMESTAMP,2,0,0,3,3,0,0,'READY')
        """);
    db.update(
        """
        INSERT INTO dividend(settlement_id,account_id,holding_unit_seconds,allocated_smp_revenue_krw,
          allocated_rec_revenue_krw,allocated_operating_cost_krw,allocated_pnl_krw,scheduled_amount_krw,status)
        VALUES(1,1,7200,3,1,1,3,3,'PENDING')
        """);
    readAudit()
        .andExpect(jsonPath("$.checks.allocatedPnlMismatchCount").value(0))
        .andExpect(jsonPath("$.checks.dividendAmountMismatchCount").value(0));
    db.update("UPDATE dividend SET allocated_operating_cost_krw=2,paid_at=CURRENT_TIMESTAMP");
    readAudit()
        .andExpect(jsonPath("$.checks.allocatedPnlMismatchCount").value(1))
        .andExpect(jsonPath("$.checks.dividendAmountMismatchCount").value(1));
    db.update("UPDATE settlement SET paid_total_krw=3");
    db.update(
        "UPDATE dividend SET allocated_operating_cost_krw=1,status='PAID',paid_amount_krw=3,paid_at=NULL");
    readAudit()
        .andExpect(jsonPath("$.checks.allocatedPnlMismatchCount").value(0))
        .andExpect(jsonPath("$.checks.dividendAmountMismatchCount").value(1));
    db.update("UPDATE dividend SET paid_at=CURRENT_TIMESTAMP");
    readAudit().andExpect(jsonPath("$.checks.dividendAmountMismatchCount").value(0));
  }

  private ResultActions readAudit() throws Exception {
    // MockMvc shares this test transaction. Production HTTP requests have separate MyBatis
    // sessions.
    mybatis.clearCache();
    return mvc.perform(get(PATH).session(session("ADMIN")));
  }

  private void issuedPlant() {
    db.update(
        "INSERT INTO plant(id,source_code,external_id,name,total_issued_units,issued_at) VALUES(1,'t','1','test',2,CURRENT_TIMESTAMP)");
    db.update(
        "INSERT INTO valuation(id,plant_id,valuation_status,analysis_status) VALUES (1,1,'SUCCESS','PENDING')");
    db.update(
        """
        INSERT INTO plant_price(plant_id,version,valuation_id,unit_price_krw,trading_status,change_reason,effective_at)
        VALUES (1,'v1',1,250,'ACTIVE','ISSUANCE',CURRENT_TIMESTAMP)
        """);
    db.update(
        "INSERT INTO account(id,kind,plant_id,initial_cash_krw,balance_krw) VALUES(1,'TRADING',1,50,50)");
    db.update(
        "INSERT INTO holding(account_id,plant_id,quantity,acquisition_cost_krw) VALUES(1,1,2,0)");
    db.update("INSERT INTO ledger_event(id,kind,issued_plant_id) VALUES(1,'ISSUE',1)");
    db.update(
        "INSERT INTO unit_entry(event_id,account_id,plant_id,delta_units,quantity_after) VALUES(1,1,1,2,2)");
    db.update("INSERT INTO ledger_event(id,kind,funded_account_id) VALUES(2,'TRADING_FUNDING',1)");
    db.update(
        "INSERT INTO cash_entry(event_id,account_id,delta_krw,balance_after_krw) VALUES(2,1,50,50)");
  }

  private static MockHttpSession session(String role) {
    var session = new MockHttpSession();
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(
            UsernamePasswordAuthenticationToken.authenticated(
                new MemberLoginResult(1L, "audit@example.com", role),
                null,
                AuthorityUtils.createAuthorityList("ROLE_" + role))));
    return session;
  }
}

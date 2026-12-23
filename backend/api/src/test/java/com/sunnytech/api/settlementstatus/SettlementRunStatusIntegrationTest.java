package com.sunnytech.api.settlementstatus;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:settlement-status;MODE=MySQL",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/trade-h2.sql,classpath:db/settlement-status-h2.sql"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class SettlementRunStatusIntegrationTest {
  private static final String PATH = "/api/v1/admin/settlement-runs/{runId}";

  @Autowired private JdbcTemplate db;
  @Autowired private MockMvc mvc;
  @Autowired private SqlSessionTemplate mybatis;

  @Test
  void oldRunKeepsItsOwnStatusWhilePaymentProgressIsCumulative() throws Exception {
    seedSettlement("COMPLETED", true);
    db.update(
        """
        INSERT INTO operation_log(id,settlement_id,operation_type,status,failure_code,started_at,completed_at)
        VALUES (40,1,'SETTLEMENT_RUN','PARTIAL_FAILED','PAYMENT_FAILED',
                TIMESTAMP '2026-12-02 01:00:00', TIMESTAMP '2026-12-02 01:00:05'),
               (41,1,'SETTLEMENT_RUN','COMPLETED',NULL,
                TIMESTAMP '2026-12-02 01:05:00', TIMESTAMP '2026-12-02 01:05:05')
        """);
    db.update("UPDATE settlement SET paid_total_krw=600");
    seedDividend(1, 400, 400, 100, "PAID");
    seedDividend(2, 200, 200, 80, "PAID");
    seedDividend(3, 0, 0, 20, "SKIPPED");
    db.update("INSERT INTO ledger_event(id,kind,settlement_id) VALUES (1,'GENERATION_REVENUE',1)");
    db.update(
        "INSERT INTO cash_entry(event_id,account_id,delta_krw,balance_after_krw) VALUES (1,10,900,100900)");
    db.update(
        """
        INSERT INTO ledger_event(id,kind,dividend_id)
        SELECT id + 1, 'DIVIDEND', id FROM dividend WHERE status='PAID'
        """);
    db.update(
        """
        INSERT INTO cash_entry(event_id,account_id,delta_krw,balance_after_krw)
        SELECT id + 1, 10, -paid_amount_krw, 100300 FROM dividend WHERE status='PAID'
        """);

    mvc.perform(get(PATH, 40).session(session("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.runId").value(40))
        .andExpect(jsonPath("$.settlementId").value(1))
        .andExpect(jsonPath("$.plantId").value(1))
        .andExpect(jsonPath("$.settlementMonth").value("2026-11"))
        .andExpect(jsonPath("$.runStatus").value("PARTIAL_FAILED"))
        .andExpect(jsonPath("$.settlementStatus").value("COMPLETED"))
        .andExpect(jsonPath("$.failureCode").value("PAYMENT_FAILED"))
        .andExpect(jsonPath("$.startedAt").value("2026-12-02T10:00:00+09:00"))
        .andExpect(jsonPath("$.completedAt").value("2026-12-02T10:00:05+09:00"))
        .andExpect(jsonPath("$.totalRecipients").value(2))
        .andExpect(jsonPath("$.paidRecipients").value(2))
        .andExpect(jsonPath("$.failedRecipients").value(0))
        .andExpect(jsonPath("$.pendingRecipients").value(0))
        .andExpect(jsonPath("$.skippedRecipients").value(1))
        .andExpect(jsonPath("$.totalScheduledAmountKrw").value(600))
        .andExpect(jsonPath("$.totalPaidAmountKrw").value(600))
        .andExpect(jsonPath("$.distributableIncomeKrw").value(900))
        .andExpect(jsonPath("$.remainingBusinessAmountKrw").value(300))
        .andExpect(jsonPath("$.settlementDurationSeconds").value(3600))
        .andExpect(jsonPath("$.totalIssuedUnits").value(2))
        .andExpect(jsonPath("$.platformUnitSeconds").value(7000))
        .andExpect(jsonPath("$.userUnitSeconds").value(200))
        .andExpect(jsonPath("$.platformAllocatedPnlKrw").value(299.25))
        .andExpect(jsonPath("$.allocationFactor").value(1))
        .andExpect(jsonPath("$.platformAmountKrw").value(299))
        .andExpect(jsonPath("$.roundingRemainderKrw").value(1))
        .andExpect(jsonPath("$.reconciliationResult").value("PASS"));
  }

  @Test
  void returnsNullMetricsBeforeSnapshotIsFixed() throws Exception {
    seedSettlement("PROCESSING", false);
    db.update(
        "INSERT INTO operation_log(id,settlement_id,operation_type,status) VALUES (1,1,'SETTLEMENT_RUN','QUEUED')");

    mvc.perform(get(PATH, 1).session(session("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.runStatus").value("QUEUED"))
        .andExpect(jsonPath("$.settlementStatus").value("PROCESSING"))
        .andExpect(jsonPath("$.totalRecipients").value(nullValue()))
        .andExpect(jsonPath("$.totalPaidAmountKrw").value(nullValue()))
        .andExpect(jsonPath("$.distributableIncomeKrw").value(nullValue()))
        .andExpect(jsonPath("$.remainingBusinessAmountKrw").value(nullValue()))
        .andExpect(jsonPath("$.settlementDurationSeconds").value(nullValue()))
        .andExpect(jsonPath("$.startedAt").value(nullValue()))
        .andExpect(jsonPath("$.reconciliationResult").value(nullValue()));
  }

  @Test
  void treatsMissingDividendsAsZero() throws Exception {
    seedSettlement("NO_DIVIDEND", true);
    db.update("UPDATE settlement SET platform_amount_krw=899,platform_unit_seconds=7200");
    db.update(
        "INSERT INTO operation_log(id,settlement_id,operation_type,status) VALUES(1,1,'SETTLEMENT_RUN','COMPLETED')");
    checkTotals(0, 0, "PASS");
    db.update("UPDATE settlement SET paid_total_krw=1");
    checkTotals(0, 1, "FAIL");
  }

  @Test
  void comparesPaidTotalAcrossPartialPaymentRestartAndCompletion() throws Exception {
    seedSettlement("PROCESSING", true);
    db.update(
        "INSERT INTO operation_log(id,settlement_id,operation_type,status) VALUES(1,1,'SETTLEMENT_RUN','PROCESSING')");
    seedDividend(1, 400, 400, 100, "PAID");
    seedDividend(2, 200, 0, 100, "PENDING");
    db.update("UPDATE dividend SET paid_at=CURRENT_TIMESTAMP WHERE status='PAID'");
    db.update("UPDATE settlement SET paid_total_krw=400");
    checkTotals(400, 0, null);
    db.update("UPDATE settlement SET paid_total_krw=401");
    checkTotals(400, 1, "FAIL");

    db.update("UPDATE operation_log SET status='PARTIAL_FAILED'");
    db.update(
        "INSERT INTO operation_log(id,settlement_id,operation_type,status) VALUES(2,1,'SETTLEMENT_RUN','COMPLETED')");
    db.update(
        "UPDATE dividend SET status='PAID',paid_at=CURRENT_TIMESTAMP,paid_amount_krw=scheduled_amount_krw");
    db.update("UPDATE settlement SET status='COMPLETED',paid_total_krw=600");
    checkTotals(600, 0, "PASS");
    db.update("UPDATE settlement SET paid_total_krw=599");
    checkTotals(600, 1, "FAIL");
    mvc.perform(get(PATH, 2).session(session("ADMIN")))
        .andExpect(jsonPath("$.reconciliationResult").value("FAIL"));
  }

  private void checkTotals(long paid, int mismatches, String result) throws Exception {
    mybatis.clearCache();
    mvc.perform(
            get("/api/v1/admin/reconciliation")
                .session(session("ADMIN"))
                .param("plantId", "1")
                .param("settlementMonth", "2026-11"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.checks.dividendAmountMismatchCount").value(mismatches));
    mvc.perform(get(PATH, 1).session(session("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalPaidAmountKrw").value(paid))
        .andExpect(jsonPath("$.reconciliationResult").value(result));
  }

  @Test
  void distinguishesPendingFailedAndSkippedWhenReconciliationFails() throws Exception {
    seedSettlement("FAILED", true);
    db.update(
        "INSERT INTO operation_log(id,settlement_id,operation_type,status,failure_code) VALUES (1,1,'SETTLEMENT_RUN','FAILED','RECONCILIATION_FAILED')");
    seedDividend(1, 400, 0, 100, "FAILED");
    seedDividend(2, 200, 0, 80, "PENDING");
    seedDividend(3, 0, 0, 20, "SKIPPED");

    mvc.perform(get(PATH, 1).session(session("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalRecipients").value(2))
        .andExpect(jsonPath("$.paidRecipients").value(0))
        .andExpect(jsonPath("$.failedRecipients").value(1))
        .andExpect(jsonPath("$.pendingRecipients").value(1))
        .andExpect(jsonPath("$.skippedRecipients").value(1))
        .andExpect(jsonPath("$.totalPaidAmountKrw").value(0))
        .andExpect(jsonPath("$.remainingBusinessAmountKrw").value(0))
        .andExpect(jsonPath("$.reconciliationResult").value("FAIL"));
  }

  @Test
  void restrictsBothHttpMethodsAndDoesNotExposeOtherOperationTypes() throws Exception {
    seedSettlement("READY", true);
    db.update(
        "INSERT INTO operation_log(id,settlement_id,operation_type,status) VALUES (1,1,'DATA_IMPORT','COMPLETED')");

    mvc.perform(get(PATH, 1)).andExpect(status().isUnauthorized());
    mvc.perform(get(PATH, 1).session(session("USER"))).andExpect(status().isForbidden());
    mvc.perform(head(PATH, 1).session(session("USER"))).andExpect(status().isForbidden());
    mvc.perform(get(PATH, 1).session(session("ADMIN")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RUN_NOT_FOUND"));
    mvc.perform(get(PATH, 999).session(session("ADMIN")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RUN_NOT_FOUND"));
    mvc.perform(get(PATH, "invalid").session(session("ADMIN")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RUN_NOT_FOUND"));
  }

  private void seedSettlement(String state, boolean fixed) {
    db.update(
        "INSERT INTO plant(id,source_code,external_id,name) VALUES (1,'test','1','Test plant')");
    db.update(
        """
        INSERT INTO settlement(id,plant_id,settlement_month,period_start_at,period_end_at,
          settlement_duration_seconds,total_issued_units,platform_unit_seconds,distributable_income_krw,
          platform_allocated_pnl_krw,allocation_factor,platform_amount_krw,rounding_remainder_krw,
          snapshot_fixed_at,status)
        VALUES (1,1,DATE '2026-11-01',TIMESTAMP '2026-11-30 14:00:00',
          TIMESTAMP '2026-11-30 15:00:00',3600,2,7000,900,299.25,1,299,1,?,?)
        """,
        fixed ? java.time.LocalDateTime.of(2026, 12, 1, 0, 0) : null,
        state);
    db.update(
        "INSERT INTO account(id,plant_id,kind,initial_cash_krw,balance_krw) VALUES (10,1,'BUSINESS',0,100300)");
  }

  private void seedDividend(long id, long scheduled, long paid, long units, String state) {
    db.update(
        "INSERT INTO member(id,email,role,status) VALUES (?,?,'USER','ACTIVE')",
        id,
        id + "@example.test");
    db.update(
        "INSERT INTO account(id,member_id,kind,initial_cash_krw,balance_krw) VALUES (?,?,'USER',0,?)",
        id,
        id,
        paid);
    db.update(
        """
        INSERT INTO dividend(settlement_id,account_id,holding_unit_seconds,allocated_smp_revenue_krw,
          allocated_rec_revenue_krw,allocated_operating_cost_krw,allocated_pnl_krw,scheduled_amount_krw,
          paid_amount_krw,status)
        VALUES (1,?,?,0,0,0,0,?,?,?)
        """,
        id,
        units,
        scheduled,
        paid,
        state);
  }

  private static MockHttpSession session(String role) {
    var session = new MockHttpSession();
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(
            UsernamePasswordAuthenticationToken.authenticated(
                new MemberLoginResult(100, "tester@example.test", role),
                null,
                AuthorityUtils.createAuthorityList("ROLE_" + role))));
    return session;
  }
}

package com.sunnytech.api.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sunnytech.api.member.dto.MemberLoginResult;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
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
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:settlement-request;MODE=MySQL",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/trade-h2.sql,classpath:db/settlement-request-h2.sql"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class SettlementRunRequestIntegrationTest {
  private static final String PATH = "/api/v1/admin/settlements/{plantId}/{month}/runs";
  @Autowired private JdbcTemplate db;
  @Autowired private MockMvc mvc;
  @Autowired private SqlSessionTemplate sessions;

  @BeforeEach
  void seed() {
    db.update(
        "INSERT INTO member (id,email,role,status) VALUES (1,'admin@example.test','ADMIN','ACTIVE')");
    db.update(
        """
        INSERT INTO plant (id,source_code,external_id,name,issued_at,operation_status,market_region,
                           rec_weight,monthly_cost_krw,total_issued_units)
        VALUES (1,'test','1','Plant 1',TIMESTAMP '2000-01-31 14:00:00','ACTIVE','R',1,0,10)
        """);
  }

  @Test
  void roundsPastThePartialHourAndQueuesOnlyOnceWhenEligibleDataArrives() throws Exception {
    db.update("UPDATE plant SET issued_at=TIMESTAMP '2000-01-31 13:00:00.000001'");
    mvc.perform(authorized(1, "2000-01", "ADMIN"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.runId").isEmpty())
        .andExpect(jsonPath("$.runStatus").isEmpty())
        .andExpect(jsonPath("$.settlementStatus").value("WAITING_DATA"))
        .andExpect(jsonPath("$.missingDataSources.length()").value(3));
    long settlementId = value("SELECT id FROM settlement");
    assertThat(value("SELECT cutoff_trade_seq FROM settlement")).isZero();
    assertThat(value("SELECT settlement_duration_seconds FROM settlement")).isEqualTo(3600);
    assertThat(db.queryForObject("SELECT period_start_at FROM settlement", LocalDateTime.class))
        .isEqualTo(LocalDateTime.of(2000, 1, 31, 14, 0));
    assertThat(value("SELECT COUNT(*) FROM operation_log")).isZero();

    addData();
    mvc.perform(authorized(1, "2000-01", "ADMIN"))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.settlementId").value(settlementId))
        .andExpect(jsonPath("$.runStatus").value("QUEUED"))
        .andExpect(jsonPath("$.settlementStatus").value("PROCESSING"));
    long runId = value("SELECT id FROM operation_log");
    mvc.perform(get("/api/v1/admin/settlement-runs/{runId}", runId).session(session("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.runId").value(runId))
        .andExpect(jsonPath("$.settlementId").value(settlementId))
        .andExpect(jsonPath("$.runStatus").value("QUEUED"))
        .andExpect(jsonPath("$.settlementStatus").value("PROCESSING"))
        .andExpect(jsonPath("$.totalScheduledAmountKrw").isEmpty());
    mvc.perform(authorized(1, "2000-01", "ADMIN"))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.runId").value(runId));
    assertThat(value("SELECT COUNT(*) FROM operation_log")).isEqualTo(1);
    assertThat(value("SELECT cutoff_trade_seq FROM settlement")).isZero();
  }

  @Test
  void skipsFinalPartialHourWithoutRequiringDataOrCreatingARun() throws Exception {
    db.update("UPDATE plant SET issued_at=TIMESTAMP '2000-01-31 14:30:00'");

    mvc.perform(authorized(1, "2000-01", "ADMIN"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.runId").isEmpty())
        .andExpect(jsonPath("$.runStatus").isEmpty())
        .andExpect(jsonPath("$.settlementStatus").value("NO_DIVIDEND"))
        .andExpect(jsonPath("$.missingDataSources").isEmpty());
    long settlementId = value("SELECT id FROM settlement");
    assertThat(value("SELECT settlement_duration_seconds FROM settlement")).isZero();
    assertThat(value("SELECT COUNT(*) FROM settlement WHERE period_start_at=period_end_at"))
        .isEqualTo(1);
    assertThat(value("SELECT COUNT(*) FROM settlement WHERE completed_at IS NOT NULL"))
        .isEqualTo(1);
    mvc.perform(authorized(1, "2000-01", "ADMIN"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.settlementId").value(settlementId))
        .andExpect(jsonPath("$.runId").isEmpty())
        .andExpect(jsonPath("$.settlementStatus").value("NO_DIVIDEND"));
    assertThat(value("SELECT COUNT(*) FROM operation_log")).isZero();
  }

  @Test
  void retriesAnUnfixedRunThatWasReturnedToWaitingData() throws Exception {
    addData();
    mvc.perform(authorized(1, "2000-01", "ADMIN")).andExpect(status().isAccepted());
    long settlementId = value("SELECT id FROM settlement");
    long firstRun = value("SELECT id FROM operation_log");
    db.update("UPDATE smp_hourly SET data_status='UNAVAILABLE'");
    db.update("UPDATE settlement SET status='WAITING_DATA'");
    db.update(
        "UPDATE operation_log SET status='FAILED', active_range_key=NULL, failure_code='SETTLEMENT_INPUT_MISSING'");
    sessions.clearCache();

    mvc.perform(authorized(1, "2000-01", "ADMIN"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.settlementId").value(settlementId))
        .andExpect(jsonPath("$.settlementStatus").value("WAITING_DATA"))
        .andExpect(jsonPath("$.runId").isEmpty())
        .andExpect(jsonPath("$.missingDataSources[0]").value("SMP"))
        .andExpect(jsonPath("$.missingDataSources.length()").value(1));
    assertThat(value("SELECT COUNT(*) FROM operation_log")).isEqualTo(1);

    db.update("UPDATE smp_hourly SET data_status='COMPLETE'");
    sessions.clearCache();
    mvc.perform(authorized(1, "2000-01", "ADMIN"))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.settlementId").value(settlementId))
        .andExpect(jsonPath("$.runStatus").value("QUEUED"));
    assertThat(value("SELECT MAX(id) FROM operation_log")).isGreaterThan(firstRun);
    assertThat(value("SELECT COUNT(*) FROM operation_log")).isEqualTo(2);
  }

  @Test
  void restartsFailedSettlementWithoutResettingItsFixedDataAndReturnsCompletedRun()
      throws Exception {
    addData();
    mvc.perform(authorized(1, "2000-01", "ADMIN")).andExpect(status().isAccepted());
    long first = value("SELECT id FROM operation_log");
    db.update("DELETE FROM generation_hourly");
    db.update(
        "UPDATE settlement SET status='FAILED', snapshot_fixed_at=UTC_TIMESTAMP(6), distributable_income_krw=999");
    db.update("UPDATE operation_log SET status='PARTIAL_FAILED', active_range_key=NULL");

    mvc.perform(authorized(1, "2000-01", "ADMIN"))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.runStatus").value("QUEUED"));
    long second = value("SELECT MAX(id) FROM operation_log");
    assertThat(second).isGreaterThan(first);
    assertThat(value("SELECT COUNT(*) FROM settlement")).isEqualTo(1);
    assertThat(value("SELECT distributable_income_krw FROM settlement")).isEqualTo(999);
    db.update("UPDATE settlement SET status='COMPLETED'");
    db.update(
        "UPDATE operation_log SET status='COMPLETED', active_range_key=NULL WHERE id=?", second);
    mvc.perform(authorized(1, "2000-01", "ADMIN"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.runId").value(second))
        .andExpect(jsonPath("$.settlementStatus").value("COMPLETED"));
  }

  @Test
  void requiresAdminAndAClosedIssuedMonth() throws Exception {
    mvc.perform(post(PATH, 1, "2000-01")).andExpect(status().isUnauthorized());
    mvc.perform(authorized(1, "2000-01", "USER")).andExpect(status().isForbidden());
    mvc.perform(authorized(1, "2000-1", "ADMIN"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_SETTLEMENT_MONTH"));
    mvc.perform(authorized(2, "2000-01", "ADMIN"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("PLANT_NOT_FOUND"));
    mvc.perform(authorized(1, "1999-12", "ADMIN"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PLANT_NOT_ISSUED_FOR_PERIOD"));
    mvc.perform(authorized(1, YearMonth.now(ZoneOffset.ofHours(9)).toString(), "ADMIN"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SETTLEMENT_MONTH_NOT_CLOSED"));
    mvc.perform(authorized("invalid", "2000-01", "ADMIN"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    assertThat(value("SELECT COUNT(*) FROM settlement")).isZero();
  }

  @Test
  void doesNotStartAnotherRunWhenResultsCannotBeRecoveredAutomatically() throws Exception {
    addData();
    mvc.perform(authorized(1, "2000-01", "ADMIN")).andExpect(status().isAccepted());
    db.update("UPDATE operation_log SET status='UNKNOWN', active_range_key=NULL");
    mvc.perform(authorized(1, "2000-01", "ADMIN"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SETTLEMENT_RECOVERY_REQUIRED"));
    assertThat(value("SELECT COUNT(*) FROM operation_log")).isEqualTo(1);
  }

  @Test
  void reportsRecoveryForStaleUnlinkedClaimWithoutStartingAnotherRun() throws Exception {
    addData();
    mvc.perform(authorized(1, "2000-01", "ADMIN")).andExpect(status().isAccepted());
    db.update("UPDATE operation_log SET status='PROCESSING', started_at=UTC_TIMESTAMP(6)");
    mvc.perform(authorized(1, "2000-01", "ADMIN"))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.runStatus").value("PROCESSING"));
    db.update("UPDATE operation_log SET started_at=TIMESTAMPADD(MINUTE,-6,UTC_TIMESTAMP(6))");
    // Each HTTP request normally has a fresh session. This test shares a transaction.
    sessions.clearCache();
    mvc.perform(authorized(1, "2000-01", "ADMIN"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SETTLEMENT_RECOVERY_REQUIRED"));
    assertThat(value("SELECT COUNT(*) FROM operation_log")).isEqualTo(1);
    db.update("UPDATE operation_log SET job_execution_id=1");
    sessions.clearCache();
    mvc.perform(authorized(1, "2000-01", "ADMIN")).andExpect(status().isAccepted());
  }

  @Test
  void allowsZeroRecVolumeWhenGenerationDoesNotEarnRec() throws Exception {
    addData();
    db.update("UPDATE plant SET rec_weight=0 WHERE id=1");
    db.update("UPDATE rec_daily SET average_price_krw=NULL, trade_volume=0");
    mvc.perform(authorized(1, "2000-01", "ADMIN"))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.runStatus").value("QUEUED"));
    assertThat(value("SELECT settlement_duration_seconds FROM settlement")).isEqualTo(3600);
  }

  private long value(String sql) {
    return db.queryForObject(sql, Long.class);
  }

  private void addData() {
    var hour = LocalDateTime.of(2000, 1, 31, 23, 0);
    db.update("INSERT INTO generation_hourly VALUES (1,?,2,'COMPLETE')", hour);
    db.update("INSERT INTO smp_hourly VALUES ('R',?,100,'COMPLETE')", hour);
    db.update(
        "INSERT INTO rec_daily VALUES ('NATIONAL',?,100,1,'COMPLETE')", LocalDate.of(2000, 1, 31));
  }

  private static MockHttpServletRequestBuilder authorized(
      Object plantId, String month, String role) {
    var session = session(role);
    var request = new MockHttpServletRequest();
    request.setSession(session);
    var tokens = new HttpSessionCsrfTokenRepository();
    var token = tokens.generateToken(request);
    tokens.saveToken(token, request, new MockHttpServletResponse());
    new XorCsrfTokenRequestAttributeHandler()
        .handle(request, new MockHttpServletResponse(), () -> token);
    var masked = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
    return post(PATH, plantId, month)
        .session(session)
        .header(masked.getHeaderName(), masked.getToken());
  }

  private static MockHttpSession session(String role) {
    var session = new MockHttpSession();
    var auth =
        UsernamePasswordAuthenticationToken.authenticated(
            new MemberLoginResult(1, "admin@example.test", role),
            null,
            AuthorityUtils.createAuthorityList("ROLE_" + role));
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(auth));
    return session;
  }
}

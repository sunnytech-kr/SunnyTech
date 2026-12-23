package com.sunnytech.api.dividend;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sunnytech.api.member.dto.MemberLoginResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
      "spring.datasource.url=jdbc:h2:mem:dividend-list;MODE=MySQL",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/trade-h2.sql"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class DividendListIntegrationTest {
  private static final String PATH = "/api/v1/dividends";
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;

  @Test
  void requiresUserRoleForListReads() throws Exception {
    mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    mvc.perform(get(PATH).session(session(1, "ADMIN"))).andExpect(status().isForbidden());
    mvc.perform(head(PATH).session(session(1, "ADMIN"))).andExpect(status().isForbidden());
  }

  @Test
  void listsOnlyMembersFixedDividendsAndAppliesAllFiltersBeforePaging() throws Exception {
    db.update(
        "INSERT INTO member(id,email,role,status) VALUES(1,'a@demo.test','USER','ACTIVE'),(2,'b@demo.test','USER','ACTIVE')");
    db.update(
        "INSERT INTO account(id,member_id,kind,initial_cash_krw,balance_krw) VALUES(1,1,'USER',0,0),(2,2,'USER',0,0)");
    db.update(
        "INSERT INTO plant(id,source_code,external_id,name) VALUES(1,'TEST','1','A'),(2,'TEST','2','B')");
    seed(1, 1, 1, "2026-01-01", "PAID", true);
    seed(2, 1, 1, "2026-02-01", "PENDING", true);
    seed(3, 1, 1, "2026-03-01", "SKIPPED", true);
    seed(4, 2, 1, "2026-03-01", "FAILED", true);
    seed(5, 1, 2, "2026-04-01", "PAID", true);
    seed(6, 1, 1, "2026-05-01", "PENDING", false);
    var user = session(1, "USER");
    mvc.perform(get(PATH).session(user).param("size", "2"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.totalElements").value(4))
        .andExpect(jsonPath("$.monthlyTotals.length()").value(1))
        .andExpect(jsonPath("$.monthlyTotals[0].paidAmountKrw").value(100))
        .andExpect(jsonPath("$.totalPages").value(2))
        .andExpect(jsonPath("$.hasNext").value(true))
        .andExpect(jsonPath("$.items.length()").value(2))
        .andExpect(jsonPath("$.items[0].dividendId").value(4))
        .andExpect(jsonPath("$.items[1].status").value("SKIPPED"))
        .andExpect(jsonPath("$.items[0].paidAmountKrw").value(org.hamcrest.Matchers.nullValue()))
        .andExpect(jsonPath("$.items[0].paidAt").value(org.hamcrest.Matchers.nullValue()));
    mvc.perform(
            get(PATH)
                .session(user)
                .param("plantId", "1")
                .param("fromMonth", "2026-01")
                .param("toMonth", "2026-03")
                .param("status", "PAID"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.items[0].settlementMonth").value("2026-01"))
        .andExpect(jsonPath("$.items[0].paidAmountKrw").value(100))
        .andExpect(jsonPath("$.items[0].paidAt").value("2026-03-01T00:00:00+09:00"))
        .andExpect(jsonPath("$.items[0].periodStartAt").value("2026-01-01T00:00:00+09:00"));
    mvc.perform(
            get(PATH)
                .session(user)
                .param("fromMonth", "2026-01")
                .param("toMonth", "2026-03")
                .param("page", "1")
                .param("size", "1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(2))
        .andExpect(jsonPath("$.hasNext").value(false))
        .andExpect(jsonPath("$.items[0].dividendId").value(1));
    mvc.perform(get(PATH).session(user).param("page", "2147483647"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty());
  }

  @Test
  void rejectsInvalidMonthRangeAndQueryValues() throws Exception {
    var user = session(1, "USER");
    mvc.perform(get(PATH).session(user).param("fromMonth", "2026-02").param("toMonth", "2026-02"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_PERIOD"));
    for (var pair :
        new String[][] {
          {"fromMonth", "2026-13"},
          {"toMonth", "2026-1"},
          {"plantId", "0"},
          {"plantId", "9007199254740992"},
          {"size", "101"},
          {"page", "-1"},
          {"status", "OTHER"}
        }) {
      mvc.perform(get(PATH).session(user).param(pair[0], pair[1]))
          .andExpect(status().isBadRequest());
    }
  }

  @Test
  void totalsUseKstPaymentMonthAcrossAllPagesWithListFilters() throws Exception {
    db.update("INSERT INTO member(id,email,role,status) VALUES(1,'a@demo.test','USER','ACTIVE')");
    db.update(
        "INSERT INTO account(id,member_id,kind,initial_cash_krw,balance_krw) VALUES(1,1,'USER',0,0)");
    db.update("INSERT INTO plant(id,source_code,external_id,name) VALUES(1,'TEST','1','A')");
    var user = session(1, "USER");
    seed(1, 1, 1, "2026-01-01", "PAID", false);
    mvc.perform(get(PATH).session(user)).andExpect(jsonPath("$.monthlyTotals").isEmpty());
    seed(2, 1, 1, "2025-10-01", "PAID", true);
    seed(3, 1, 1, "2025-11-01", "PAID", true);
    seed(4, 1, 1, "2025-12-01", "PAID", true);
    db.update("UPDATE dividend SET paid_at='2025-12-31 14:59:59' WHERE id=2");
    db.update("UPDATE dividend SET paid_at='2025-12-31 15:00:00' WHERE id IN (3,4)");
    mvc.perform(get(PATH + "?status=PENDING").session(user))
        .andExpect(jsonPath("$.monthlyTotals").isEmpty());
    mvc.perform(get(PATH + "?plantId=2").session(user))
        .andExpect(jsonPath("$.monthlyTotals").isEmpty());
    mvc.perform(get(PATH + "?fromMonth=2025-11&toMonth=2025-12").session(user))
        .andExpect(jsonPath("$.monthlyTotals.length()").value(1))
        .andExpect(jsonPath("$.monthlyTotals[0].paidAmountKrw").value(100));
    mvc.perform(get(PATH + "?status=PAID&page=3&size=1").session(user))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty())
        .andExpect(jsonPath("$.monthlyTotals.length()").value(2))
        .andExpect(jsonPath("$.monthlyTotals[0].month").value("2026-01"))
        .andExpect(jsonPath("$.monthlyTotals[0].paidAmountKrw").value(200))
        .andExpect(jsonPath("$.monthlyTotals[0].count").value(2))
        .andExpect(jsonPath("$.monthlyTotals[1].month").value("2025-12"))
        .andExpect(jsonPath("$.monthlyTotals[1].paidAmountKrw").value(100));
  }

  @ParameterizedTest
  @CsvSource({
    "id,dividendId",
    "plant_id,plantId",
    "scheduled_amount_krw,scheduledAmountKrw",
    "paid_amount_krw,paidAmountKrw",
    "holding_unit_seconds,holdingUnitSeconds"
  })
  void rejectsUnsafeHistoricalNumbersAndReturnsExactBoundary(String column, String field)
      throws Exception {
    long max = 9_007_199_254_740_991L;
    db.update(
        "INSERT INTO member(id,email,role,status) VALUES(1,'limit@example.test','USER','ACTIVE')");
    db.update(
        "INSERT INTO account(id,member_id,kind,initial_cash_krw,balance_krw) VALUES(1,1,'USER',0,0)");
    db.update(
        "INSERT INTO plant(id,source_code,external_id,name) VALUES(?,'TEST','1','A'),(?,'TEST','2','B')",
        max,
        max + 1);
    for (int i = 0; i < 2; i++) {
      long value = max + i;
      long dividendId = column.equals("id") ? value : i + 1;
      long plantId = column.equals("plant_id") ? value : max;
      seed(dividendId, plantId, 1, i == 0 ? "2026-01-01" : "2026-02-01", "PAID", true);
      if (!column.equals("id") && !column.equals("plant_id")) {
        db.update("UPDATE dividend SET " + column + "=? WHERE id=?", value, dividendId);
      }
    }
    mvc.perform(get(PATH).session(session(1, "USER")).param("toMonth", "2026-02"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0]." + field).value(max));
    mvc.perform(get(PATH).session(session(1, "USER")).param("fromMonth", "2026-02"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("DIVIDEND_DATA_INTEGRITY_ERROR"));
  }

  private void seed(long id, long plant, long account, String month, String status, boolean fixed) {
    db.update(
        """
        INSERT INTO settlement(id,plant_id,settlement_month,period_start_at,period_end_at,
            settlement_duration_seconds,snapshot_fixed_at,status)
        VALUES(?,?,?,TIMESTAMP '2025-12-31 15:00:00',TIMESTAMP '2026-01-31 15:00:00',2678400,?,'READY')
        """,
        id,
        plant,
        month,
        fixed ? java.sql.Timestamp.valueOf("2026-02-01 00:00:00") : null);
    db.update(
        """
        INSERT INTO dividend(id,settlement_id,account_id,holding_unit_seconds,allocated_smp_revenue_krw,
            allocated_rec_revenue_krw,allocated_operating_cost_krw,allocated_pnl_krw,scheduled_amount_krw,
            paid_amount_krw,status,paid_at)
        VALUES(?,?,?,100,100,0,0,100,?,?,?,?)
        """,
        id,
        id,
        account,
        status.equals("SKIPPED") ? 0 : 100,
        status.equals("PAID") ? 100 : 0,
        status,
        status.equals("PAID") ? java.sql.Timestamp.valueOf("2026-02-28 15:00:00") : null);
  }

  private static MockHttpSession session(long id, String role) {
    var session = new MockHttpSession();
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(
            UsernamePasswordAuthenticationToken.authenticated(
                new MemberLoginResult(id, "test@example.test", role),
                null,
                AuthorityUtils.createAuthorityList("ROLE_" + role))));
    return session;
  }
}

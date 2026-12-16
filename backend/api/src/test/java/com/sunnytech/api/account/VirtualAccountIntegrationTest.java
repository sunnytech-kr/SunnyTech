package com.sunnytech.api.account;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sunnytech.api.member.dto.MemberLoginResult;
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
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:virtual-account;MODE=MySQL",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/member-signup-h2.sql"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
class VirtualAccountIntegrationTest {
  private static final String PATH = "/api/v1/accounts/me";

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void prepareAccounts() {
    jdbc.update("DELETE FROM account");
    jdbc.update("DELETE FROM `member`");
    for (int memberId : new int[] {1, 2, 3}) {
      jdbc.update(
          "INSERT INTO `member` (id, email, password_hash, role, status, created_at, updated_at)"
              + " VALUES (?, ?, 'unused', 'USER', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
          memberId,
          memberId + "@example.com");
    }
    insertAccount(11, 1, 9_500_000);
    insertAccount(22, 2, 7_000_000);
  }

  @Test
  void returnsOnlyTheSessionMembersAccountAndCurrentBalance() throws Exception {
    mvc.perform(get(PATH).session(session(2, "USER")).param("memberId", "1"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(
            content()
                .json(
                    """
                    {
                      "accountId": 22,
                      "initialCashKrw": 10000000,
                      "availableCashKrw": 7000000,
                      "currency": "KRW"
                    }
                    """,
                    org.springframework.test.json.JsonCompareMode.STRICT));
  }

  @Test
  void anonymousRequestIsUnauthorized() throws Exception {
    mvc.perform(get(PATH))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
  }

  @Test
  void adminCannotReadUserAccount() throws Exception {
    mvc.perform(get(PATH).session(session(2, "ADMIN")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
  }

  @Test
  void adminCannotReadUserAccountWithHead() throws Exception {
    mvc.perform(head(PATH).session(session(2, "ADMIN"))).andExpect(status().isForbidden());
  }

  @Test
  void missingUserAccountIsReported() throws Exception {
    mvc.perform(get(PATH).session(session(3, "USER")))
        .andExpect(status().isNotFound())
        .andExpect(content().json("{\"code\":\"ACCOUNT_NOT_FOUND\"}"));
  }

  private void insertAccount(long accountId, long memberId, long balance) {
    jdbc.update(
        "INSERT INTO account (id, member_id, kind, initial_cash_krw, balance_krw, created_at,"
            + " updated_at) VALUES (?, ?, 'USER', 10000000, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
        accountId,
        memberId,
        balance);
  }

  private MockHttpSession session(long memberId, String role) {
    var principal = new MemberLoginResult(memberId, memberId + "@example.com", role);
    var auth =
        UsernamePasswordAuthenticationToken.authenticated(
            principal, null, AuthorityUtils.createAuthorityList("ROLE_" + role));
    var session = new MockHttpSession();
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(auth));
    return session;
  }
}

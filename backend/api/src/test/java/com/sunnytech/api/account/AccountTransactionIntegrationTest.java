package com.sunnytech.api.account;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:account-transactions;MODE=MySQL",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/member-signup-h2.sql",
      "spring.sql.init.data-locations=classpath:db/account-transactions-data.sql"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
class AccountTransactionIntegrationTest {
  private static final String PATH = "/api/v1/accounts/me/transactions";

  @Autowired private MockMvc mvc;

  @Test
  void returnsOnlySessionMembersEntriesWithHistoricalBalancesAndReferences() throws Exception {
    mvc.perform(get(PATH).session(session("USER")).param("memberId", "2").param("accountId", "22"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(
            content()
                .json(
                    """
                    {
                      "items": [
                        {"transactionId":4,"type":"DIVIDEND","direction":"CREDIT",
                         "amountKrw":1200,"balanceAfterKrw":9991700,"referenceId":51,
                         "createdAt":"2026-12-02T00:00:00+09:00"},
                        {"transactionId":3,"type":"REDEEM","direction":"CREDIT",
                         "amountKrw":10500,"balanceAfterKrw":9990500,"referenceId":42,
                         "createdAt":"2026-12-01T00:00:00+09:00"},
                        {"transactionId":2,"type":"BUY","direction":"DEBIT",
                         "amountKrw":20000,"balanceAfterKrw":9980000,"referenceId":41,
                         "createdAt":"2026-12-01T00:00:00+09:00"},
                        {"transactionId":1,"type":"INITIAL_CREDIT","direction":"CREDIT",
                         "amountKrw":10000000,"balanceAfterKrw":10000000,"referenceId":11,
                         "createdAt":"2026-11-30T23:59:59+09:00"}
                      ],
                      "page":0,"size":20,"totalElements":4,"totalPages":1,"hasNext":false
                    }
                    """,
                    JsonCompareMode.STRICT));
  }

  @ParameterizedTest
  @CsvSource({"INITIAL_CREDIT,1", "BUY,2", "REDEEM,3", "DIVIDEND,4"})
  void typeAppliesToBothListAndCount(String type, int transactionId) throws Exception {
    mvc.perform(get(PATH).session(session("USER")).param("type", type))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].transactionId").value(transactionId));
  }

  @ParameterizedTest
  @CsvSource({"0,3,true", "1,2,false"})
  void pagesSameTimeEntriesWithinHalfOpenKstPeriod(String page, int id, boolean hasNext)
      throws Exception {
    mvc.perform(
            get(PATH)
                .session(session("USER"))
                .param("from", "2026-12-01")
                .param("to", "2026-12-02")
                .param("page", page)
                .param("size", "1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].transactionId").value(id))
        .andExpect(jsonPath("$.totalElements").value(2))
        .andExpect(jsonPath("$.totalPages").value(2))
        .andExpect(jsonPath("$.hasNext").value(hasNext));
  }

  @Test
  void combinedFiltersWithoutMatchesReturnAnEmptyPage() throws Exception {
    mvc.perform(get(PATH).session(session("USER")).param("type", "BUY").param("from", "2026-12-02"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty())
        .andExpect(jsonPath("$.totalElements").value(0))
        .andExpect(jsonPath("$.totalPages").value(0))
        .andExpect(jsonPath("$.hasNext").value(false));
  }

  @ParameterizedTest
  @CsvSource({
    "type,TRADING_FUNDING,INVALID_REQUEST",
    "type,buy,INVALID_REQUEST",
    "size,101,INVALID_REQUEST",
    "page,-1,INVALID_REQUEST",
    "from,2026-02-30,INVALID_PERIOD",
    "from,2026-12-02,INVALID_PERIOD",
    "from,2026-12-03,INVALID_PERIOD"
  })
  void rejectsInvalidFilters(String name, String value, String code) throws Exception {
    mvc.perform(get(PATH).session(session("USER")).param(name, value).param("to", "2026-12-02"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(code));
  }

  @Test
  void requiresUserRole() throws Exception {
    mvc.perform(get(PATH))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    mvc.perform(get(PATH).session(session("ADMIN")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    mvc.perform(head(PATH).session(session("ADMIN"))).andExpect(status().isForbidden());
  }

  private MockHttpSession session(String role) {
    var principal = new MemberLoginResult(1L, "1@example.com", role);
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

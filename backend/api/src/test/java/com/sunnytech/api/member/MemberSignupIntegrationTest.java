package com.sunnytech.api.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.servlet.mvc.method.annotation.RequestResponseBodyMethodProcessor;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MemberSignupIntegrationTest {
  private static final String VALID_PASSWORD = "hello1!a";
  private static final String MYSQL_URL = System.getenv("SUNNYTECH_TEST_DB_URL");
  private static final String LABEL = "a".repeat(63);
  private static final String LONG_EMAIL = "b".repeat(63) + "@" + LABEL + "." + LABEL + "." + LABEL;

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper json;

  @DynamicPropertySource
  static void configureDataSource(DynamicPropertyRegistry properties) {
    if (MYSQL_URL == null) {
      properties.add("spring.datasource.url", () -> "jdbc:h2:mem:signup;MODE=MySQL");
      properties.add("spring.sql.init.mode", () -> "always");
      properties.add("spring.sql.init.schema-locations", () -> "classpath:db/member-signup-h2.sql");
      return;
    }

    // 테스트 초기화에서 데이터가 삭제되므로 로컬 전용 스키마만 허용한다.
    if (!MYSQL_URL.matches(
        "jdbc:mysql://(?:127\\.0\\.0\\.1|localhost)(?::[0-9]+)?/sunnytech_signup_test(?:\\?.*)?")) {
      throw new IllegalArgumentException("Use the local sunnytech_signup_test schema for tests");
    }
    properties.add("spring.datasource.url", () -> MYSQL_URL);
    properties.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
    properties.add("spring.flyway.enabled", () -> true);
    properties.add(
        "spring.datasource.username", () -> testEnvironment("SUNNYTECH_TEST_DB_USERNAME"));
    properties.add(
        "spring.datasource.password", () -> testEnvironment("SUNNYTECH_TEST_DB_PASSWORD"));
  }

  @BeforeEach
  void clearTestRows() {
    jdbc.update("DELETE FROM cash_entry");
    jdbc.update("DELETE FROM ledger_event");
    jdbc.update("DELETE FROM account");
    jdbc.update("DELETE FROM `member`");
  }

  @Test
  void createsMemberAndCreditsTenMillionWon() throws Exception {
    LocalDateTime beforeSignup = LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1);
    MvcResult result =
        signUp(" Example@Example.com ", VALID_PASSWORD)
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.memberId").isNumber())
            .andExpect(jsonPath("$.accountId").isNumber())
            .andExpect(jsonPath("$.initialCashKrw").value(10_000_000))
            .andExpect(jsonPath("$.availableCashKrw").value(10_000_000))
            .andReturn();
    JsonNode response = responseBody(result);
    assertThat(response.fieldNames())
        .toIterable()
        .containsExactlyInAnyOrder("memberId", "accountId", "initialCashKrw", "availableCashKrw");
    long memberId = response.required("memberId").longValue();
    long accountId = response.required("accountId").longValue();
    assertThat(memberId).isPositive();
    assertThat(accountId).isPositive();

    assertRowCounts(1);
    var member = jdbc.queryForMap("SELECT * FROM `member` WHERE id = ?", memberId);
    assertThat(member)
        .containsEntry("email", "example@example.com")
        .containsEntry("role", "USER")
        .containsEntry("status", "ACTIVE");
    String hash = (String) member.get("password_hash");
    assertThat(hash).isNotEqualTo(VALID_PASSWORD);
    assertThat(new BCryptPasswordEncoder().matches(VALID_PASSWORD, hash)).isTrue();

    var account = jdbc.queryForMap("SELECT * FROM account WHERE id = ?", accountId);
    assertThat(account)
        .containsEntry("member_id", memberId)
        .containsEntry("plant_id", null)
        .containsEntry("kind", "USER")
        .containsEntry("initial_cash_krw", 10_000_000L)
        .containsEntry("balance_krw", 10_000_000L);
    var event =
        jdbc.queryForMap("SELECT * FROM ledger_event WHERE funded_account_id = ?", accountId);
    assertThat(event)
        .containsEntry("kind", "INITIAL_CREDIT")
        .containsEntry("trade_id", null)
        .containsEntry("dividend_id", null)
        .containsEntry("settlement_id", null)
        .containsEntry("issued_plant_id", null);
    var entry = jdbc.queryForMap("SELECT * FROM cash_entry WHERE account_id = ?", accountId);
    assertThat(entry)
        .containsEntry("event_id", event.get("id"))
        .containsEntry("delta_krw", 10_000_000L)
        .containsEntry("balance_after_krw", 10_000_000L);
    Long ledgerBalance =
        jdbc.queryForObject(
            "SELECT SUM(delta_krw) FROM cash_entry WHERE account_id = ?", Long.class, accountId);
    assertThat(account.get("balance_krw")).isEqualTo(ledgerBalance);

    LocalDateTime createdAt =
        jdbc.queryForObject(
            "SELECT created_at FROM `member` WHERE id = ?", LocalDateTime.class, memberId);
    assertThat(createdAt).isBetween(beforeSignup, LocalDateTime.now(ZoneOffset.UTC).plusSeconds(1));
    assertThat(account.get("created_at")).isEqualTo(member.get("created_at"));
    assertThat(event.get("created_at")).isEqualTo(member.get("created_at"));
    assertThat(entry.get("created_at")).isEqualTo(member.get("created_at"));
  }

  @Test
  void acceptsMaximumLengthEmailAndPassword() throws Exception {
    assertThat(LONG_EMAIL).hasSize(255);
    signUp(LONG_EMAIL, "Abcd1234!" + "x".repeat(11)).andExpect(status().isCreated());
  }

  @Test
  void databaseRejectsInvalidInitialCreditLedgerWrites() throws Exception {
    signUp("ledger@example.com", VALID_PASSWORD).andExpect(status().isCreated());
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO cash_entry (event_id, account_id, delta_krw, balance_after_krw, created_at)
                    SELECT event_id, account_id, delta_krw, balance_after_krw, created_at FROM cash_entry
                    """))
        .isInstanceOf(DuplicateKeyException.class);
    assertConstraintRejected("UPDATE cash_entry SET delta_krw = 0", "ck_cash_entry_delta");
    assertConstraintRejected(
        "UPDATE ledger_event SET kind = 'BUY'", "ck_ledger_event_reference_kind");
    assertRowCounts(1);
  }

  @Test
  void doesNotLogPasswordsOrHashesInDebugMode() throws Exception {
    Logger bodyLogger = (Logger) LoggerFactory.getLogger(RequestResponseBodyMethodProcessor.class);
    Logger apiLogger = (Logger) LoggerFactory.getLogger("com.sunnytech.api");
    Logger mapperLogger =
        (Logger) LoggerFactory.getLogger("com.sunnytech.api.member.repository.MemberMapper");
    Level bodyLevel = bodyLogger.getLevel();
    Level apiLevel = apiLogger.getLevel();
    boolean bodyAdditive = bodyLogger.isAdditive();
    boolean mapperAdditive = mapperLogger.isAdditive();
    ListAppender<ILoggingEvent> bodyLogs = new ListAppender<>();
    ListAppender<ILoggingEvent> mapperLogs = new ListAppender<>();
    bodyLogs.start();
    mapperLogs.start();
    bodyLogger.addAppender(bodyLogs);
    mapperLogger.addAppender(mapperLogs);
    bodyLogger.setAdditive(false);
    mapperLogger.setAdditive(false);
    try {
      bodyLogger.setLevel(Level.DEBUG);
      apiLogger.setLevel(Level.DEBUG);
      signUp("log@example.com", VALID_PASSWORD).andExpect(status().isCreated());
      String hash = jdbc.queryForObject("SELECT password_hash FROM `member`", String.class);
      assertThat(hash).isNotBlank();

      var bodyMessages = bodyLogs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
      assertThat(bodyMessages.stream().anyMatch(message -> message.startsWith("Read "))).isTrue();
      assertSoftly(
          assertions -> {
            assertions
                .assertThat(
                    bodyMessages.stream().anyMatch(message -> message.contains(VALID_PASSWORD)))
                .as("request body logs contain the plaintext password")
                .isFalse();
            assertions
                .assertThat(
                    mapperLogs.list.stream()
                        .map(ILoggingEvent::getFormattedMessage)
                        .anyMatch(message -> message.contains(hash)))
                .as("mapper logs contain the BCrypt hash")
                .isFalse();
          });
    } finally {
      bodyLogger.setLevel(bodyLevel);
      apiLogger.setLevel(apiLevel);
      bodyLogger.setAdditive(bodyAdditive);
      mapperLogger.setAdditive(mapperAdditive);
      bodyLogger.detachAppender(bodyLogs);
      mapperLogger.detachAppender(mapperLogs);
      bodyLogs.stop();
      mapperLogs.stop();
    }
  }

  @Test
  void doesNotLogPlaintextTokenFromMalformedJsonInWebDebugMode() throws Exception {
    String malformedPassword = "testCredential1";
    Logger webLogger = (Logger) LoggerFactory.getLogger("org.springframework.web");
    Level previousLevel = webLogger.getLevel();
    boolean previousAdditive = webLogger.isAdditive();
    ListAppender<ILoggingEvent> webLogs = new ListAppender<>();
    webLogs.start();
    webLogger.addAppender(webLogs);
    webLogger.setAdditive(false);
    try {
      webLogger.setLevel(Level.DEBUG);
      submit("{\"email\":\"name@example.com\",\"password\":" + malformedPassword + "$}")
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
      assertRowCounts(0);
      assertThat(webLogs.list).isNotEmpty();
      assertThat(
              webLogs.list.stream()
                  .filter(
                      event ->
                          event.getFormattedMessage().contains(malformedPassword)
                              || (event.getThrowableProxy() != null
                                  && ThrowableProxyUtil.asString(event.getThrowableProxy())
                                      .contains(malformedPassword)))
                  .map(ILoggingEvent::getLoggerName)
                  .distinct()
                  .toList())
          .as("web loggers that disclose an invalid password token")
          .isEmpty();
    } finally {
      webLogger.setLevel(previousLevel);
      webLogger.setAdditive(previousAdditive);
      webLogger.detachAppender(webLogs);
      webLogs.stop();
    }
  }

  @ParameterizedTest
  @MethodSource("invalidRequests")
  void rejectsInvalidRequestsWithoutCreatingFinancialRows(String body, String code)
      throws Exception {
    submit(body)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(code))
        .andExpect(jsonPath("$.message").isNotEmpty());
    assertRowCounts(0);
  }

  static Stream<Arguments> invalidRequests() {
    Stream<Arguments> invalidEmails =
        Stream.of(
                "null",
                "\"\"",
                "\" \"",
                "\"wrong-email\"",
                "\"name@\"",
                "\"@example.com\"",
                "\"name..tag@example.com\"",
                "\"name@-example.com\"",
                "\"name@exam ple.com\"",
                "\"z" + LONG_EMAIL + "\"",
                "123",
                "[\"name@example.com\"]")
            .map(
                email ->
                    arguments(
                        "{\"email\":" + email + ",\"password\":\"hello1!a\"}", "INVALID_EMAIL"));
    Stream<Arguments> invalidPasswords =
        Stream.of(
                "null",
                "\"\"",
                "\"abc12!x\"",
                "\"abc12!" + "x".repeat(15) + "\"",
                "\"abc12345\"",
                "\"abcdefg!\"",
                "\"1234567!\"",
                "\" abc123!\"",
                "\"abc123! \"",
                "\"abc123!한\"",
                "12345678",
                "{\"value\":\"hello1!a\"}")
            .map(
                password ->
                    arguments(
                        "{\"email\":\"name@example.com\",\"password\":" + password + "}",
                        "INVALID_PASSWORD"));
    return Stream.concat(
        Stream.concat(invalidEmails, invalidPasswords),
        Stream.of(
            arguments("{\"password\":\"hello1!a\"}", "INVALID_EMAIL"),
            arguments("{\"email\":\"name@example.com\"}", "INVALID_PASSWORD"),
            arguments("{\"email\":", "INVALID_REQUEST"),
            arguments("[]", "INVALID_REQUEST"),
            arguments("null", "INVALID_REQUEST"),
            arguments("", "INVALID_REQUEST"),
            arguments(
                """
                {"email":"name@example.com","password":"hello1!a","email":"other@example.com"}
                """,
                "INVALID_REQUEST"),
            arguments(
                """
                {"email":"name@example.com","password":"hello1!a","password":"hello2!a"}
                """,
                "INVALID_REQUEST"),
            arguments(
                "{\"email\":\"name@example.com\",\"password\":\"hello1!a\"}{}",
                "INVALID_REQUEST")));
  }

  @Test
  void duplicateNormalizedEmailDoesNotIssueAnotherCredit() throws Exception {
    signUp("name@example.com", VALID_PASSWORD).andExpect(status().isCreated());
    signUp(" NAME@Example.com ", VALID_PASSWORD)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_EXISTS"));
    assertRowCounts(1);
  }

  @Test
  void concurrentSignupForSameEmailCreatesOneCredit() throws Exception {
    ExecutorService workers = Executors.newFixedThreadPool(2);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    Callable<MvcResult> signup =
        () -> {
          ready.countDown();
          assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
          return signUp("race@example.com", VALID_PASSWORD).andReturn();
        };
    try {
      var first = workers.submit(signup);
      var second = workers.submit(signup);
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      MvcResult a = first.get(10, TimeUnit.SECONDS);
      MvcResult b = second.get(10, TimeUnit.SECONDS);
      assertThat(new int[] {a.getResponse().getStatus(), b.getResponse().getStatus()})
          .containsExactlyInAnyOrder(201, 409);
      MvcResult conflict = a.getResponse().getStatus() == 409 ? a : b;
      assertThat(responseBody(conflict).required("code").asText())
          .isEqualTo("EMAIL_ALREADY_EXISTS");
      assertRowCounts(1);
    } finally {
      workers.shutdownNow();
    }
  }

  @Test
  void failedFinalBalanceUpdateRollsBackMemberAccountAndLedger() throws Exception {
    jdbc.execute(
        "ALTER TABLE account ADD CONSTRAINT ck_test_reject_credit CHECK (balance_krw = 0)");
    try {
      assertThatThrownBy(() -> signUp("rollback@example.com", VALID_PASSWORD))
          .hasCauseInstanceOf(DataAccessException.class)
          .hasRootCauseInstanceOf(SQLException.class)
          .satisfies(
              failure ->
                  assertThat(NestedExceptionUtils.getMostSpecificCause(failure).getMessage())
                      .containsIgnoringCase("ck_test_reject_credit"));
      assertRowCounts(0);
    } finally {
      String dropCheck = MYSQL_URL == null ? "DROP CONSTRAINT" : "DROP CHECK";
      jdbc.execute("ALTER TABLE account " + dropCheck + " ck_test_reject_credit");
    }
    signUp("rollback@example.com", VALID_PASSWORD).andExpect(status().isCreated());
    assertRowCounts(1);
  }

  @Test
  void otherMemberUniqueViolationDoesNotReportDuplicateEmail() throws Exception {
    jdbc.execute("CREATE UNIQUE INDEX uk_test_member_role ON `member` (`role`)");
    try {
      signUp("first@example.com", VALID_PASSWORD).andExpect(status().isCreated());
      assertThatThrownBy(() -> signUp("second@example.com", VALID_PASSWORD))
          .hasCauseInstanceOf(DataAccessException.class)
          .hasRootCauseInstanceOf(SQLException.class);
      assertRowCounts(1);
    } finally {
      if (MYSQL_URL == null) {
        jdbc.execute("DROP INDEX uk_test_member_role");
      } else {
        jdbc.execute("DROP INDEX uk_test_member_role ON `member`");
      }
    }
  }

  private ResultActions signUp(String email, String password) throws Exception {
    var body = json.createObjectNode().put("email", email).put("password", password);
    return submit(body.toString());
  }

  private ResultActions submit(String body) throws Exception {
    return mvc.perform(
        post("/api/v1/members").contentType(MediaType.APPLICATION_JSON).content(body));
  }

  private JsonNode responseBody(MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsByteArray());
  }

  private void assertRowCounts(long expected) {
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM `member`", Long.class))
        .isEqualTo(expected);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account", Long.class)).isEqualTo(expected);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_event", Long.class))
        .isEqualTo(expected);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM cash_entry", Long.class))
        .isEqualTo(expected);
  }

  private void assertConstraintRejected(String sql, String constraint) {
    assertThatThrownBy(() -> jdbc.update(sql))
        .isInstanceOf(DataAccessException.class)
        .hasRootCauseInstanceOf(SQLException.class)
        .satisfies(
            failure ->
                assertThat(NestedExceptionUtils.getMostSpecificCause(failure).getMessage())
                    .containsIgnoringCase(constraint));
  }

  private static String testEnvironment(String name) {
    String value = System.getenv(name);
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " is required for MySQL tests");
    }
    return value;
  }
}

package com.sunnytech.api.tradingstatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sunnytech.api.global.exception.BusinessException;
import com.sunnytech.api.tradingstatus.dto.PlantTradingStatusRequest;
import com.sunnytech.api.tradingstatus.service.PlantTradingStatusService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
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
      "spring.datasource.url=jdbc:h2:mem:tradingstatus;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/trading-status-h2.sql,classpath:db/migration/V3__plant_price_status_change_reason.sql,classpath:db/migration/V4__separate_admin_trading_status.sql",
      "sunnytech.security.allowed-origins=https://frontend.example"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(PlantTradingStatusIntegrationTest.TimeConfiguration.class)
class PlantTradingStatusIntegrationTest {
  private static final String PATH = "/api/v1/admin/plants/{plantId}/trading-status";
  private static final Instant NOW = Instant.parse("2026-12-09T01:00:00Z");
  @Autowired JdbcTemplate db;
  @Autowired MockMvc mvc;
  @Autowired PlantTradingStatusService service;
  @Autowired MutableClock clock;

  @BeforeEach
  void seed() {
    clock.set(NOW);
    db.update("DELETE FROM plant_trading_status_history");
    db.update("UPDATE plant SET current_version=NULL");
    db.update("DELETE FROM plant_price");
    db.update("DELETE FROM plant");
    seedLegacy(db);
  }

  private static void seedLegacy(JdbcTemplate jdbc) {
    jdbc.update(
        "INSERT INTO plant (id,operation_start_date,operation_end_date,issued_at,updated_at) VALUES (1,DATE '2000-01-01',DATE '2999-12-31',TIMESTAMP '2020-01-01 00:00:00',TIMESTAMP '2020-01-01 00:00:00')");
    jdbc.update(
        "INSERT INTO plant_price (plant_id,version,valuation_id,unit_price_krw,trading_status,change_reason,effective_at,valid_until_at) VALUES (1,'v1',77,10000,'ACTIVE','INITIAL_ISSUANCE',TIMESTAMP '2020-01-01 00:00:00',TIMESTAMP '2999-12-31 00:00:00')");
    jdbc.update("UPDATE plant SET current_version='v1'");
  }

  @Test
  void initialActiveNoopKeepsItsIssuedTimestampAcrossMetadataAndPriceUpdates() {
    var request = new PlantTradingStatusRequest("ACTIVE", "확인");
    var first = service.change(1, request);
    db.update("UPDATE plant SET updated_at=TIMESTAMP '2026-12-08 00:00:00'");
    var afterMetadata = service.change(1, request);
    assertThat(afterMetadata.updatedAt()).isEqualTo(first.updatedAt());
    refreshPrice("v2");
    var afterPrice = service.change(1, request);
    assertThat(afterPrice.updatedAt()).isEqualTo(first.updatedAt());
    assertThat(afterPrice.priceVersion()).isEqualTo("v2");
    assertThat(db.queryForObject("SELECT admin_trading_status FROM plant", String.class))
        .isEqualTo("ACTIVE");
    assertThat(db.queryForObject("SELECT admin_status_updated_at FROM plant", LocalDateTime.class))
        .isEqualTo(LocalDateTime.of(2020, 1, 1, 0, 0));
    assertThat(db.queryForObject("SELECT updated_at FROM plant", LocalDateTime.class))
        .isEqualTo(LocalDateTime.of(2026, 12, 10, 0, 0));
    assertThat(historyCount()).isZero();
    assertThat(db.queryForObject("SELECT COUNT(*) FROM plant_price", Long.class)).isEqualTo(2);
  }

  @Test
  void initializesMissingStateFieldsWithoutOverwritingExistingTimesOrPlantMetadata() {
    var issued = LocalDateTime.of(2020, 1, 1, 0, 0);
    var metadata = LocalDateTime.of(2026, 12, 8, 0, 0);
    db.update("UPDATE plant SET updated_at=?", metadata);
    assertThat(
            service
                .change(1, new PlantTradingStatusRequest("ACTIVE", "초기 확인"))
                .updatedAt()
                .withOffsetSameInstant(ZoneOffset.UTC)
                .toLocalDateTime())
        .isEqualTo(issued);
    assertThat(db.queryForObject("SELECT updated_at FROM plant", LocalDateTime.class))
        .isEqualTo(metadata);

    db.update("UPDATE plant SET admin_trading_status='SUSPENDED',admin_status_updated_at=NULL");
    var partial = service.change(1, new PlantTradingStatusRequest("SUSPENDED", "부분 복원"));
    assertThat(partial.updatedAt().withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime())
        .isEqualTo(metadata);
    db.update("UPDATE plant SET updated_at=TIMESTAMP '2026-12-09 00:00:00'");
    assertThat(service.change(1, new PlantTradingStatusRequest("SUSPENDED", "다시 확인")).updatedAt())
        .isEqualTo(partial.updatedAt());

    db.update("UPDATE plant SET admin_trading_status=NULL");
    assertThat(service.change(1, new PlantTradingStatusRequest("ACTIVE", "상태 복원")).updatedAt())
        .isEqualTo(partial.updatedAt());
    assertThat(db.queryForObject("SELECT admin_trading_status FROM plant", String.class))
        .isEqualTo("ACTIVE");
    assertThat(historyCount()).isZero();
    assertThat(db.queryForObject("SELECT COUNT(*) FROM plant_price", Long.class)).isEqualTo(1);
  }

  @Test
  void concurrentInitialActiveNoopsPersistOneStableBaselineWithoutHistory() throws Exception {
    var before = db.queryForMap("SELECT * FROM plant_price");
    runConcurrent(
        List.of("ACTIVE", "ACTIVE", "ACTIVE", "ACTIVE", "ACTIVE", "ACTIVE", "ACTIVE", "ACTIVE"));
    assertThat(db.queryForObject("SELECT admin_trading_status FROM plant", String.class))
        .isEqualTo("ACTIVE");
    assertThat(db.queryForObject("SELECT admin_status_updated_at FROM plant", LocalDateTime.class))
        .isEqualTo(LocalDateTime.of(2020, 1, 1, 0, 0));
    assertThat(db.queryForObject("SELECT updated_at FROM plant", LocalDateTime.class))
        .isEqualTo(LocalDateTime.of(2020, 1, 1, 0, 0));
    assertThat(db.queryForMap("SELECT * FROM plant_price")).isEqualTo(before);
    assertThat(historyCount()).isZero();
  }

  @Test
  void recordsIntentAndHistoryWithoutChangingAnyPriceOrVersion() throws Exception {
    Map<String, Object> price = db.queryForMap("SELECT * FROM plant_price");
    mvc.perform(request("ADMIN", 1, "{\"status\":\"SUSPENDED\",\"reason\":\"  점검  \"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.priceVersion").value("v1"))
        .andExpect(jsonPath("$.previousStatus").value("ACTIVE"))
        .andExpect(jsonPath("$.status").value("SUSPENDED"))
        .andExpect(jsonPath("$.buyable").value(false))
        .andExpect(jsonPath("$.redeemable").value(true))
        .andExpect(jsonPath("$.updatedAt").value("2026-12-09T10:00:00+09:00"));
    assertThat(db.queryForMap("SELECT * FROM plant_price")).isEqualTo(price);
    assertThat(db.queryForObject("SELECT current_version FROM plant", String.class))
        .isEqualTo("v1");
    var history = db.queryForMap("SELECT * FROM plant_trading_status_history");
    assertThat(history.get("PREVIOUS_STATUS")).isEqualTo("ACTIVE");
    assertThat(history.get("STATUS")).isEqualTo("SUSPENDED");
    assertThat(history.get("REASON")).isEqualTo("점검");
    assertThat(history.get("PRICE_VERSION")).isEqualTo("v1");
    assertThat(db.queryForObject("SELECT admin_status_updated_at FROM plant", LocalDateTime.class))
        .isEqualTo(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
    clock.set(NOW.plusSeconds(30));
    var repeated = service.change(1, new PlantTradingStatusRequest("SUSPENDED", "재시도"));
    assertThat(repeated.updatedAt().toInstant()).isEqualTo(NOW);
    assertThat(historyCount()).isEqualTo(1);
    var resumed = service.change(1, new PlantTradingStatusRequest("ACTIVE", "복구"));
    assertThat(resumed.buyable()).isTrue();
    assertThat(resumed.priceVersion()).isEqualTo("v1");
    assertThat(historyCount()).isEqualTo(2);
    assertThat(db.queryForMap("SELECT * FROM plant_price")).isEqualTo(price);
  }

  @Test
  void allowsExpiredAndFuturePricesToBeSuspendedAndResumed() throws Exception {
    for (String expiry : List.of("2021-01-01 00:00:00", "2999-12-31 00:00:00")) {
      db.update(
          "UPDATE plant_price SET valid_until_at=?,effective_at=TIMESTAMP '2020-01-01 00:00:00'",
          expiry);
      if (expiry.startsWith("2999"))
        db.update("UPDATE plant_price SET effective_at=TIMESTAMP '2999-01-01 00:00:00'");
      var price = db.queryForMap("SELECT * FROM plant_price");
      for (String target : List.of("SUSPENDED", "ACTIVE")) {
        mvc.perform(request("ADMIN", 1, "{\"status\":\"" + target + "\",\"reason\":\"점검\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value(target))
            .andExpect(jsonPath("$.buyable").value(false))
            .andExpect(jsonPath("$.redeemable").value(false));
      }
      assertThat(db.queryForMap("SELECT * FROM plant_price")).isEqualTo(price);
    }
    assertThat(historyCount()).isEqualTo(4);
  }

  @Test
  void refreshingPriceRestoresActivePermissionButPreservesSuspendedIntent() {
    db.update("UPDATE plant_price SET valid_until_at=TIMESTAMP '2021-01-01 00:00:00'");
    service.change(1, new PlantTradingStatusRequest("SUSPENDED", "중단"));
    service.change(1, new PlantTradingStatusRequest("ACTIVE", "재개"));
    assertThat(service.change(1, new PlantTradingStatusRequest("ACTIVE", "확인")).buyable())
        .isFalse();
    refreshPrice("v2");
    assertThat(service.change(1, new PlantTradingStatusRequest("ACTIVE", "확인")).buyable()).isTrue();
    service.change(1, new PlantTradingStatusRequest("SUSPENDED", "중단"));
    var statusTime =
        db.queryForObject("SELECT admin_status_updated_at FROM plant", LocalDateTime.class);
    refreshPrice("v3");
    var suspended = service.change(1, new PlantTradingStatusRequest("SUSPENDED", "확인"));
    assertThat(suspended.priceVersion()).isEqualTo("v3");
    assertThat(suspended.buyable()).isFalse();
    assertThat(suspended.redeemable()).isTrue();
    assertThat(suspended.updatedAt().toLocalDateTime()).isEqualTo(statusTime.plusHours(9));
    assertThat(historyCount()).isEqualTo(3);
  }

  private void refreshPrice(String version) {
    db.update(
        "INSERT INTO plant_price (plant_id,version,valuation_id,unit_price_krw,trading_status,change_reason,effective_at,valid_until_at) VALUES (1,?,77,11000,'ACTIVE','REVALUATION',TIMESTAMP '2026-12-09 01:00:00',TIMESTAMP '2027-01-01 00:00:00')",
        version);
    db.update(
        "UPDATE plant SET current_version=?,updated_at=TIMESTAMP '2026-12-10 00:00:00'", version);
  }

  @Test
  void usesInjectedClockAtPriceAndKoreanCalendarBoundaries() {
    db.update(
        "UPDATE plant_price SET effective_at=TIMESTAMP '2026-12-09 01:00:00',valid_until_at=TIMESTAMP '2026-12-09 02:00:00'");
    clock.set(NOW.minusNanos(1000));
    assertThat(service.change(1, new PlantTradingStatusRequest("ACTIVE", "확인")).redeemable())
        .isFalse();
    clock.set(NOW);
    assertThat(service.change(1, new PlantTradingStatusRequest("ACTIVE", "확인")).buyable()).isTrue();
    clock.set(NOW.plusSeconds(3600).minusNanos(1000));
    assertThat(service.change(1, new PlantTradingStatusRequest("ACTIVE", "확인")).buyable()).isTrue();
    clock.set(NOW.plusSeconds(3600));
    assertThat(service.change(1, new PlantTradingStatusRequest("ACTIVE", "확인")).redeemable())
        .isFalse();
    db.update(
        "UPDATE plant_price SET effective_at=TIMESTAMP '2020-01-01 00:00:00',valid_until_at=NULL");
    db.update(
        "UPDATE plant SET operation_start_date=DATE '2026-12-09',operation_end_date=DATE '2026-12-09'");
    clock.set(Instant.parse("2026-12-08T14:59:59.999999Z"));
    assertThat(service.change(1, new PlantTradingStatusRequest("ACTIVE", "확인")).redeemable())
        .isFalse();
    clock.set(Instant.parse("2026-12-08T15:00:00Z"));
    assertThat(service.change(1, new PlantTradingStatusRequest("ACTIVE", "확인")).buyable()).isTrue();
    clock.set(Instant.parse("2026-12-09T14:59:59.999999Z"));
    assertThat(service.change(1, new PlantTradingStatusRequest("ACTIVE", "확인")).buyable()).isTrue();
    clock.set(Instant.parse("2026-12-09T15:00:00Z"));
    var ended = service.change(1, new PlantTradingStatusRequest("ACTIVE", "확인"));
    assertThat(ended.buyable()).isFalse();
    assertThat(ended.redeemable()).isTrue();
    assertThat(historyCount()).isZero();
  }

  @Test
  void rollsBackHistoryWhenUpdatingAdministratorStatusFails() {
    db.execute(
        "ALTER TABLE plant ADD CONSTRAINT reject_suspend CHECK (admin_trading_status <> 'SUSPENDED')");
    try {
      assertThatThrownBy(() -> service.change(1, new PlantTradingStatusRequest("SUSPENDED", "중단")))
          .isInstanceOf(DataAccessException.class);
      assertThat(historyCount()).isZero();
      assertThat(db.queryForObject("SELECT admin_trading_status FROM plant", String.class))
          .isNull();
      assertThat(db.queryForObject("SELECT updated_at FROM plant", LocalDateTime.class))
          .isEqualTo(LocalDateTime.of(2020, 1, 1, 0, 0));
    } finally {
      db.execute("ALTER TABLE plant DROP CONSTRAINT reject_suspend");
    }
  }

  @Test
  void serializesSameAndMixedConcurrentRequestsIntoAConsistentHistoryChain() throws Exception {
    runConcurrent(
        List.of(
            "SUSPENDED",
            "SUSPENDED",
            "SUSPENDED",
            "SUSPENDED",
            "SUSPENDED",
            "SUSPENDED",
            "SUSPENDED",
            "SUSPENDED"));
    assertThat(historyCount()).isEqualTo(1);
    runConcurrent(
        List.of(
            "ACTIVE",
            "SUSPENDED",
            "ACTIVE",
            "SUSPENDED",
            "ACTIVE",
            "SUSPENDED",
            "ACTIVE",
            "SUSPENDED"));
    String previous = "ACTIVE";
    for (var row : db.queryForList("SELECT * FROM plant_trading_status_history ORDER BY id")) {
      assertThat(row.get("PREVIOUS_STATUS")).isEqualTo(previous);
      assertThat(row.get("STATUS")).isNotEqualTo(previous);
      assertThat(row.get("PRICE_VERSION")).isEqualTo("v1");
      previous = (String) row.get("STATUS");
    }
    assertThat(db.queryForObject("SELECT admin_trading_status FROM plant", String.class))
        .isEqualTo(previous);
    assertThat(db.queryForObject("SELECT COUNT(*) FROM plant_price", Long.class)).isEqualTo(1);
  }

  private void runConcurrent(List<String> targets) throws Exception {
    var pool = Executors.newFixedThreadPool(targets.size());
    var start = new CountDownLatch(1);
    try {
      List<Future<?>> futures = new ArrayList<>();
      for (String target : targets)
        futures.add(
            pool.submit(
                () -> {
                  start.await();
                  return service.change(1, new PlantTradingStatusRequest(target, "상태변경"));
                }));
      start.countDown();
      for (var future : futures) future.get(20, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void validatesJsonTypesBoundsAndUnsupportedClosedRequests() throws Exception {
    for (String body :
        List.of(
            "{}",
            "null",
            "{",
            "{\"status\":\"CLOSED\",\"reason\":\"a\"}",
            "{\"status\":\"DRAFT\",\"reason\":\"a\"}",
            "{\"status\":\"ACTIVE\",\"reason\":\" \"}",
            "{\"status\":\"ACTIVE\",\"reason\":\"" + "x".repeat(256) + "\"}"))
      mvc.perform(request("ADMIN", 1, body))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    for (String value : List.of("5", "true", "[]", "{}", "null")) {
      mvc.perform(request("ADMIN", 1, "{\"status\":\"ACTIVE\",\"reason\":" + value + "}"))
          .andExpect(status().isBadRequest());
      mvc.perform(request("ADMIN", 1, "{\"status\":" + value + ",\"reason\":\"점검\"}"))
          .andExpect(status().isBadRequest());
    }
    mvc.perform(request("ADMIN", 0, "{\"status\":\"ACTIVE\",\"reason\":\"a\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(request("ADMIN", "bad-id", "{\"status\":\"ACTIVE\",\"reason\":\"a\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(request("ADMIN", 2, "{\"status\":\"ACTIVE\",\"reason\":\"a\"}"))
        .andExpect(status().isNotFound());
    mvc.perform(
            request(
                "ADMIN", 1, "{\"status\":\"SUSPENDED\",\"reason\":\" " + "가".repeat(255) + " \"}"))
        .andExpect(status().isOk());
    assertThat(db.queryForObject("SELECT reason FROM plant_trading_status_history", String.class))
        .hasSize(255);
  }

  @Test
  void preventsUnissuedDraftOrClosedProductsFromReopening() {
    for (String lifecycle : List.of("DRAFT", "CLOSED")) {
      db.update("UPDATE plant_price SET trading_status=?", lifecycle);
      db.update("UPDATE plant SET admin_trading_status='ACTIVE'");
      assertThatThrownBy(() -> service.change(1, new PlantTradingStatusRequest("ACTIVE", "복귀")))
          .isInstanceOf(BusinessException.class);
      db.update("UPDATE plant SET admin_trading_status=?", lifecycle);
      db.update("UPDATE plant_price SET trading_status='ACTIVE'");
      assertThatThrownBy(() -> service.change(1, new PlantTradingStatusRequest("SUSPENDED", "중단")))
          .isInstanceOf(BusinessException.class);
    }
    db.update("UPDATE plant SET admin_trading_status=NULL,issued_at=NULL");
    assertThatThrownBy(() -> service.change(1, new PlantTradingStatusRequest("ACTIVE", "개시")))
        .isInstanceOf(BusinessException.class);
    db.update("UPDATE plant SET issued_at=TIMESTAMP '2020-01-01 00:00:00',current_version=NULL");
    assertThatThrownBy(() -> service.change(1, new PlantTradingStatusRequest("ACTIVE", "개시")))
        .isInstanceOf(BusinessException.class);
    assertThat(historyCount()).isZero();
  }

  @Test
  void backfillsLegacySuspendedIntentWithoutChangingExpiredPrices() {
    var source =
        new DriverManagerDataSource("jdbc:h2:mem:backfill;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    var scripts =
        new ResourceDatabasePopulator(
            new ClassPathResource("db/trading-status-h2.sql"),
            new ClassPathResource("db/migration/V3__plant_price_status_change_reason.sql"));
    scripts.execute(source);
    var jdbc = new JdbcTemplate(source);
    seedLegacy(jdbc);
    jdbc.update(
        "UPDATE plant_price SET trading_status='SUSPENDED',valid_until_at=TIMESTAMP '2021-01-01 00:00:00'");
    var price = jdbc.queryForMap("SELECT * FROM plant_price");
    new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V4__separate_admin_trading_status.sql"))
        .execute(source);
    assertThat(jdbc.queryForObject("SELECT admin_trading_status FROM plant", String.class))
        .isEqualTo("SUSPENDED");
    assertThat(
            jdbc.queryForObject("SELECT admin_status_updated_at FROM plant", LocalDateTime.class))
        .isEqualTo(LocalDateTime.of(2020, 1, 1, 0, 0));
    assertThat(jdbc.queryForMap("SELECT * FROM plant_price")).isEqualTo(price);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM plant_trading_status_history", Long.class))
        .isZero();
  }

  @Test
  void requiresAdminCsrfAndCredentialedPatchCors() throws Exception {
    String body = "{\"status\":\"SUSPENDED\",\"reason\":\"중단\"}";
    mvc.perform(request("USER", 1, body))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    mvc.perform(request(null, 1, body)).andExpect(status().isUnauthorized());
    mvc.perform(
            patch(PATH, 1).session(session("ADMIN")).contentType("application/json").content(body))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INVALID_CSRF_TOKEN"));
    mvc.perform(
            options(PATH, 1)
                .header("Origin", "https://frontend.example")
                .header("Access-Control-Request-Method", "PATCH")
                .header("Access-Control-Request-Headers", "Content-Type,X-CSRF-TOKEN"))
        .andExpect(status().isOk())
        .andExpect(header().string("Access-Control-Allow-Origin", "https://frontend.example"))
        .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
    assertThat(historyCount()).isZero();
  }

  private long historyCount() {
    return db.queryForObject("SELECT COUNT(*) FROM plant_trading_status_history", Long.class);
  }

  private static MockHttpSession session(String role) {
    var session = new MockHttpSession();
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(
            UsernamePasswordAuthenticationToken.authenticated(
                "member", null, AuthorityUtils.createAuthorityList("ROLE_" + role))));
    return session;
  }

  private static MockHttpServletRequestBuilder request(String role, Object id, String body) {
    var session = role == null ? new MockHttpSession() : session(role);
    var request = new MockHttpServletRequest();
    request.setSession(session);
    var response = new MockHttpServletResponse();
    var csrf = new HttpSessionCsrfTokenRepository();
    var token = csrf.generateToken(request);
    csrf.saveToken(token, request, response);
    new XorCsrfTokenRequestAttributeHandler().handle(request, response, () -> token);
    var masked = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
    return patch(PATH, id)
        .session(session)
        .header(masked.getHeaderName(), masked.getToken())
        .contentType("application/json")
        .content(body);
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class TimeConfiguration {
    @Bean
    @Primary
    MutableClock mutableClock() {
      return new MutableClock();
    }
  }

  static class MutableClock extends Clock {
    private final AtomicReference<Instant> instant = new AtomicReference<>(NOW);

    void set(Instant value) {
      instant.set(value);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return Clock.fixed(instant(), zone);
    }

    @Override
    public Instant instant() {
      return instant.get();
    }
  }
}

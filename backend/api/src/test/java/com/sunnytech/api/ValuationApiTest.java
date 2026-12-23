package com.sunnytech.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sunnytech.api.analysis.service.RiskService;
import com.sunnytech.api.forecast.service.ForecastService;
import com.sunnytech.api.valuation.repository.ValuationMapper;
import com.sunnytech.api.valuation.schedule.PriceRefresh;
import com.sunnytech.api.valuation.service.ValuationService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:valuation;MODE=MySQL",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/issuance-h2.sql"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ValuationApiTest {
  private static final String URL = "/api/v1/admin/plants/1/valuations";
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @MockitoBean ForecastService forecasts;
  @MockitoBean Clock clock;
  @MockitoBean RiskService risks;

  @BeforeEach
  void setup() {
    db.execute("ALTER TABLE plant ADD COLUMN IF NOT EXISTS admin_trading_status VARCHAR(32)");
    db.update("UPDATE plant SET current_version=NULL");
    for (var table :
        List.of("plant_price", "valuation", "forecast_month", "forecast", "plant", "member"))
      db.update("DELETE FROM " + table);
    db.update(
        "INSERT INTO member(id,email,role,status) VALUES(1,'admin@test.io','ADMIN','ACTIVE')");
    db.update(
        "INSERT INTO"
            + " plant(id,source_code,external_id,name,operation_start_date,operation_end_date,discount_rate_pct,rec_weight,monthly_cost_krw)"
            + " VALUES(1,'KOEN','1:1','Test','2020-01-01','2027-04-15',0,1.25,500)");
    when(clock.instant()).thenReturn(Instant.parse("2026-02-28T15:00:00Z"));
    when(risks.risk(eq(1L), any(), any(), eq(500L))).thenReturn("LOW");
    var start = YearMonth.of(2026, 3);
    var months =
        IntStream.range(0, 12)
            .mapToObj(
                i ->
                    new ForecastService.Month(
                        start.plusMonths(i),
                        BigDecimal.valueOf(1000),
                        BigDecimal.valueOf(100),
                        BigDecimal.valueOf(60000)))
            .toList();
    when(forecasts.forecast(eq(1L), any(), eq(start), eq(12)))
        .thenReturn(
            new ForecastService.Result(
                start.minusMonths(1).atEndOfMonth(), "seasonal-mean-v1", months, List.of()));
  }

  private MockHttpServletRequestBuilder request() {
    return authenticate(post(URL), "ADMIN");
  }

  private void issued() {
    db.update(
        "INSERT INTO valuation(id,plant_id,valuation_status,analysis_status)"
            + " VALUES(99,1,'SUCCESS','NOT_REQUESTED')");
    db.update(
        "INSERT INTO"
            + " plant_price(plant_id,version,valuation_id,unit_price_krw,trading_status,change_reason,effective_at)"
            + " VALUES(1,'v1',99,100,'ACTIVE','INITIAL_ISSUANCE','2025-01-01')");
    db.update(
        "UPDATE plant SET"
            + " issued_at='2025-01-01',total_issued_units=100,current_version='v1',admin_trading_status='SUSPENDED'");
  }

  @Autowired ValuationMapper mapper;
  @Autowired ValuationService valuations;

  @Test
  void refreshOnlyWhenActiveAndDueAndShareResultWithAdmin() throws Exception {
    var job = new PriceRefresh(mapper, valuations, clock);
    job.refresh();
    issued();
    db.update("UPDATE plant SET operation_status='ACTIVE'");
    db.update("UPDATE plant_price SET valid_until_at='2026-02-28 14:00:00'");
    job.refresh();
    db.update("UPDATE plant SET admin_trading_status='ACTIVE'");
    db.update("UPDATE plant_price SET valid_until_at='2026-02-28 16:00:01'");
    job.refresh();
    verifyNoInteractions(forecasts);
    db.update("UPDATE plant_price SET valid_until_at='2026-02-28 16:00:00'");
    job.refresh();
    assertThat(db.queryForObject("SELECT current_version FROM plant", String.class))
        .isEqualTo("v2");
    job.refresh();
    mvc.perform(request()).andExpect(status().isOk());
    verify(forecasts).forecast(eq(1L), any(), any(), eq(12));
    assertThat(db.queryForObject("SELECT COUNT(*) FROM plant_price", Integer.class)).isEqualTo(2);
  }

  @Test
  void refreshIncludesFinalKoreanDayUntilMidnight() {
    issued();
    db.update(
        "UPDATE plant SET operation_status='ACTIVE',admin_trading_status='ACTIVE',"
            + " operation_end_date='2026-03-01'");
    db.update("UPDATE plant_price SET valid_until_at='2026-03-01 14:00:00'");
    var service = mock(ValuationService.class);
    var job = new PriceRefresh(mapper, service, clock);
    when(clock.instant()).thenReturn(Instant.parse("2026-03-01T14:59:59Z"));
    job.refresh();
    verify(service).value(1L);

    when(clock.instant()).thenReturn(Instant.parse("2026-03-01T15:00:00Z"));
    job.refresh();
    verifyNoMoreInteractions(service);
  }

  @Test
  void oneFailedPlantDoesNotBlockTheNext() {
    var candidates = mock(ValuationMapper.class);
    var service = mock(ValuationService.class);
    when(candidates.duePlantIds(any(), any(), any(), any(), any())).thenReturn(List.of(1L, 2L));
    when(service.value(1L)).thenThrow(new IllegalStateException());
    new PriceRefresh(candidates, service, clock).refresh();
    verify(service).value(2L);
  }

  @Test
  void expiredPriceRetriesAfterForecastFailure() {
    issued();
    db.update("UPDATE plant SET operation_status='ACTIVE',admin_trading_status='ACTIVE'");
    db.update("UPDATE plant_price SET valid_until_at='2026-02-28 14:00:00'");
    var job = new PriceRefresh(mapper, valuations, clock);
    doThrow(new IllegalStateException()).when(forecasts).forecast(eq(1L), any(), any(), eq(12));
    job.refresh();
    assertThat(db.queryForObject("SELECT current_version FROM plant", String.class))
        .isEqualTo("v1");
    job.refresh();
    verify(forecasts, times(2)).forecast(eq(1L), any(), any(), eq(12));
  }

  private void changeCapacity() throws Exception {
    mvc.perform(
            authenticate(patch("/api/v1/admin/plants/1"), "ADMIN")
                .contentType("application/json")
                .content("{\"capacityKw\":250}"))
        .andExpect(status().isOk());
  }

  @Test
  void changedTermsRequireFreshValuationEvenAtSameClockTick() throws Exception {
    mvc.perform(request()).andExpect(status().isOk());
    changeCapacity();
    mvc.perform(authenticate(post("/api/v1/admin/plants/1/issuance"), "ADMIN"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VALUATION_UNAVAILABLE"));
    mvc.perform(request()).andExpect(status().isOk());
    changeCapacity();
    mvc.perform(request()).andExpect(status().isOk());
    assertThat(db.queryForList("SELECT valuation_status FROM valuation ORDER BY id", String.class))
        .containsExactly("SUPERSEDED", "SUCCESS");
    assertThat(db.queryForObject("SELECT COUNT(*) FROM forecast_month", Integer.class))
        .isEqualTo(24);
  }

  @Test
  void preventsPublishingAcrossDraftEdit() throws Exception {
    when(risks.risk(eq(1L), any(), any(), eq(500L)))
        .thenAnswer(
            call -> {
              changeCapacity();
              return "LOW";
            });
    mvc.perform(request())
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VALUATION_IN_PROGRESS"));
    assertThat(db.queryForObject("SELECT COUNT(*) FROM valuation", Integer.class)).isZero();
  }

  @Test
  void draftReplaysOnceAndProratesLastMonth() throws Exception {
    // Monthly net is 174500 KRW for 13 full months plus half of April.
    mvc.perform(request())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.issued").value(false))
        .andExpect(jsonPath("$.estimatedPlantValueKrw").value(2355750))
        .andExpect(jsonPath("$.priceChanged").value(false))
        .andExpect(jsonPath("$.priceVersion").doesNotExist());
    mvc.perform(request())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.dataAsOf").value("2026-02-28"));
    assertThat(db.queryForObject("SELECT risk_level FROM valuation", String.class))
        .isEqualTo("LOW");
    verify(forecasts).forecast(eq(1L), any(), any(), eq(12));
    assertThat(db.queryForObject("SELECT COUNT(*) FROM forecast_month", Integer.class))
        .isEqualTo(12);
    assertThat(db.queryForObject("SELECT COUNT(*) FROM plant_price", Integer.class)).isZero();
  }

  @Test
  void sameDayReplayReflectsIssuanceWithoutClaimingRevaluation() throws Exception {
    mvc.perform(request()).andExpect(status().isOk()).andExpect(jsonPath("$.issued").value(false));
    db.update(
        """
        INSERT INTO plant_price(plant_id,version,valuation_id,unit_price_krw,trading_status,change_reason,effective_at)
        SELECT plant_id,'v1',id,100,'ACTIVE','INITIAL_ISSUANCE',valued_at FROM valuation
        """);
    db.update(
        "UPDATE plant SET current_version='v1',issued_at='2026-02-28 15:00:00',total_issued_units=23557 WHERE id=1");

    mvc.perform(request())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.issued").value(true))
        .andExpect(jsonPath("$.priceChanged").value(false))
        .andExpect(jsonPath("$.previousUnitPriceKrw").doesNotExist())
        .andExpect(jsonPath("$.newUnitPriceKrw").doesNotExist())
        .andExpect(jsonPath("$.priceVersion").doesNotExist());
    verify(forecasts).forecast(eq(1L), any(), any(), eq(12));
    assertThat(db.queryForObject("SELECT COUNT(*) FROM plant_price", Integer.class)).isOne();
  }

  @Test
  void issuedKeepsAdminSuspensionAndRefreshesExpiry() throws Exception {
    issued();
    for (int i = 0; i < 2; i++)
      mvc.perform(request())
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.issued").value(true))
          .andExpect(jsonPath("$.priceChanged").value(true))
          .andExpect(jsonPath("$.previousUnitPriceKrw").value(100))
          .andExpect(jsonPath("$.newUnitPriceKrw").value(23557))
          .andExpect(jsonPath("$.priceVersion").value("v2"));
    assertThat(
            db.queryForObject(
                "SELECT COUNT(*) FROM plant p JOIN plant_price pp ON pp.plant_id=p.id AND"
                    + " pp.version=p.current_version WHERE p.admin_trading_status='SUSPENDED' AND"
                    + " pp.trading_status='SUSPENDED' AND pp.version='v2' AND"
                    + " pp.valid_until_at=TIMESTAMPADD(HOUR,24,pp.effective_at)",
                Integer.class))
        .isEqualTo(1);
  }

  @Test
  void annualDividendRoundsEachMonthlyUnitShare() throws Exception {
    issued();
    db.update("UPDATE plant SET monthly_cost_krw=501");
    mvc.perform(request()).andExpect(status().isOk());
    assertThat(
            db.queryForObject(
                "SELECT annual_dividend_per_unit_krw FROM valuation WHERE"
                    + " valuation_status='SUCCESS' AND forecast_id IS NOT NULL",
                Long.class))
        .isEqualTo(1744L * 12);
  }

  @Test
  void discountsUsingMonthlyEquivalentOfAnnualRate() throws Exception {
    db.update("UPDATE plant SET discount_rate_pct=8");
    mvc.perform(request())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.estimatedPlantValueKrw").value(2249292));
  }

  @Test
  void priceWriteFailureRollsBackForecastAndValuation() throws Exception {
    issued();
    db.update(
        "INSERT INTO"
            + " plant_price(plant_id,version,valuation_id,unit_price_krw,trading_status,change_reason,effective_at)"
            + " VALUES(1,'v2',99,100,'ACTIVE','TEST','2025-01-02')");
    mvc.perform(request())
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("VALUATION_FAILED"));
    assertThat(db.queryForObject("SELECT COUNT(*) FROM forecast", Integer.class)).isZero();
    assertThat(db.queryForObject("SELECT COUNT(*) FROM valuation", Integer.class)).isEqualTo(1);
    assertThat(db.queryForObject("SELECT current_version FROM plant", String.class))
        .isEqualTo("v1");
  }

  @Test
  void unavailablePreservesPrice() throws Exception {
    issued();
    doThrow(new IllegalStateException())
        .when(forecasts)
        .forecast(anyLong(), any(), any(), anyInt());
    mvc.perform(request())
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("FORECAST_UNAVAILABLE"));
    assertThat(db.queryForObject("SELECT current_version FROM plant", String.class))
        .isEqualTo("v1");
  }

  @Test
  void missingInputAndUnauthorizedCallsNeverInvokePrediction() throws Exception {
    db.update("UPDATE plant SET rec_weight=NULL");
    mvc.perform(authenticate(post(URL), "USER")).andExpect(status().isForbidden());
    mvc.perform(request())
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VALUATION_DATA_INCOMPLETE"));
    verifyNoInteractions(forecasts);
  }

  private static MockHttpServletRequestBuilder authenticate(
      MockHttpServletRequestBuilder builder, String role) {
    var session = new MockHttpSession();
    var auth =
        UsernamePasswordAuthenticationToken.authenticated(
            new com.sunnytech.api.member.dto.MemberLoginResult(1, "admin@test.io", role),
            null,
            AuthorityUtils.createAuthorityList("ROLE_" + role));
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(auth));
    var request = new MockHttpServletRequest();
    request.setSession(session);
    var tokens = new HttpSessionCsrfTokenRepository();
    var token = tokens.generateToken(request);
    tokens.saveToken(token, request, new MockHttpServletResponse());
    new XorCsrfTokenRequestAttributeHandler()
        .handle(request, new MockHttpServletResponse(), () -> token);
    var masked = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
    return builder.session(session).header(masked.getHeaderName(), masked.getToken());
  }
}

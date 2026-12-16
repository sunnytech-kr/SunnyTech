package com.sunnytech.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sunnytech.api.forecast.service.ForecastService;
import com.sunnytech.api.member.dto.MemberLoginResult;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:simulation;MODE=MySQL")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql(
    scripts = "/db/read-api-schema.sql",
    statements = {
      "ALTER TABLE plant ADD COLUMN admin_trading_status VARCHAR(32)",
      "ALTER TABLE account ADD COLUMN member_id BIGINT",
      "ALTER TABLE account ADD COLUMN balance_krw BIGINT",
      "ALTER TABLE account ADD COLUMN initial_cash_krw BIGINT"
    },
    executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Transactional
class SimulationApiTest {
  static final OffsetDateTime NOW = OffsetDateTime.parse("2027-01-16T12:00:00+09:00");

  @TestConfiguration
  static class TimeConfig {
    @Bean
    @Primary
    Clock simulationClock() {
      return Clock.fixed(NOW.toInstant(), ZoneOffset.UTC);
    }
  }

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @MockitoBean ForecastService forecasts;

  @BeforeEach
  void prepare() {
    db.update(
        "INSERT INTO plant"
            + " (id,operation_end_date,rec_weight,monthly_cost_krw,current_version,total_issued_units,operation_status,issued_at)"
            + " VALUES (1,'2030-01-01',1.25,70000,'v1',100,'ACTIVE','2026-12-01')");
    db.update("INSERT INTO plant_price VALUES (1,'v1',1,10000,'ACTIVE','2026-12-01','2027-02-01')");
    db.update(
        "INSERT INTO account VALUES (1,1,'TRADING',NULL,0,0),(2,NULL,'USER',3,100000,100000)");
    db.update("INSERT INTO holding VALUES (1,1,10),(2,1,90)");
  }

  private void forecast(int requested, int available) {
    YearMonth first = YearMonth.from(NOW);
    var months =
        IntStream.range(0, available)
            .mapToObj(
                i ->
                    new ForecastService.Month(
                        first.plusMonths(i),
                        BigDecimal.valueOf(1000),
                        BigDecimal.valueOf(100),
                        BigDecimal.valueOf(56000)))
            .toList();
    when(forecasts.forecast(1, NOW, first, requested))
        .thenReturn(
            new ForecastService.Result(
                NOW.toLocalDate().minusMonths(1), "test", months, List.of()));
  }

  private MockHttpServletRequestBuilder request(String fields) {
    return post("/api/v1/plants/1/simulation")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{" + fields + "}");
  }

  @Test
  void anonymousAmountUsesBothPartialMonthsAndOnlyInvestedPrincipal() throws Exception {
    forecast(2, 2);
    // floor(10000 * 15.5/31) + floor(10000 * 15.5/28).
    mvc.perform(
            request(
                "\"investmentAmountKrw\":100999,\"holdingMonths\":1,\"assumedSellPriceKrw\":10500"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.quantity").value(10))
        .andExpect(jsonPath("$.estimatedDividendKrw").value(10535))
        .andExpect(jsonPath("$.estimatedTradingPnlKrw").value(5000))
        .andExpect(jsonPath("$.estimatedProceedsKrw").value(115535))
        .andExpect(jsonPath("$.estimatedReturnPct").value(15.535))
        .andExpect(jsonPath("$.unusedAmountKrw").value(999))
        .andExpect(jsonPath("$.stockAvailable").value(true))
        .andExpect(jsonPath("$.affordable").value(nullValue()));
  }

  @Test
  void signedInQuantityUsesThirteenForecastsWithoutTrading() throws Exception {
    forecast(13, 13);
    var auth =
        new UsernamePasswordAuthenticationToken(
            new MemberLoginResult(3, "user@test.io", "USER"), null, List.of());
    mvc.perform(
            request("\"quantity\":11,\"holdingMonths\":12,\"assumedSellPriceKrw\":0")
                .sessionAttr(
                    HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                    new SecurityContextImpl(auth)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.estimatedDividendKrw").value(132000))
        .andExpect(jsonPath("$.estimatedTradingPnlKrw").value(-110000))
        .andExpect(jsonPath("$.stockAvailable").value(false))
        .andExpect(jsonPath("$.affordable").value(false));
    assertThat(db.queryForObject("SELECT balance_krw FROM account WHERE member_id=3", Long.class))
        .isEqualTo(100000L);
    assertThat(db.queryForList("SELECT quantity FROM holding ORDER BY account_id", Long.class))
        .containsExactly(10L, 90L);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "\"quantity\":1,\"investmentAmountKrw\":1|INVALID_INVESTMENT_INPUT",
        "\"quantity\":1.1|INVALID_INVESTMENT_INPUT",
        "\"quantity\":1,\"holdingMonths\":2|INVALID_HORIZON",
        "\"quantity\":1,\"holdingMonths\":6,\"assumedSellPriceKrw\":-1|INVALID_SELL_PRICE",
        "\"investmentAmountKrw\":9999,\"holdingMonths\":6,\"assumedSellPriceKrw\":1|ZERO_PURCHASE_QUANTITY"
      })
  void rejectsBadInputBeforeForecast(String fields, String code) throws Exception {
    mvc.perform(request(fields))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value(code));
    verifyNoInteractions(forecasts);
  }

  @Test
  void refusesBeforeOperation() throws Exception {
    db.update("UPDATE plant SET operation_start_date='2027-02-01'");
    mvc.perform(request("\"quantity\":1,\"holdingMonths\":1,\"assumedSellPriceKrw\":10000"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_HORIZON"));
    verifyNoInteractions(forecasts);
  }

  @Test
  void allowsFirstOperatingDay() throws Exception {
    db.update("UPDATE plant SET operation_start_date='2027-01-16'");
    forecast(2, 2);
    mvc.perform(request("\"quantity\":1,\"holdingMonths\":1,\"assumedSellPriceKrw\":10000"))
        .andExpect(status().isOk());
  }

  @Test
  void refusesOutOfOperationHorizon() throws Exception {
    String fields = "\"quantity\":1,\"holdingMonths\":3,\"assumedSellPriceKrw\":20000";
    db.update("UPDATE plant SET operation_end_date='2027-04-15'");
    mvc.perform(request(fields))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_HORIZON"));
    verifyNoInteractions(forecasts);
  }

  @Test
  void expiredAtExactUtcBoundary() throws Exception {
    String fields = "\"quantity\":1,\"holdingMonths\":3,\"assumedSellPriceKrw\":20000";
    db.update("UPDATE plant_price SET valid_until_at='2027-01-16 03:00:00'");
    mvc.perform(request(fields))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PRICE_EXPIRED"));
    verifyNoInteractions(forecasts);
  }

  @Test
  void missingLastMonthCannotBeTreatedAsZero() throws Exception {
    forecast(4, 3);
    mvc.perform(request("\"quantity\":1,\"holdingMonths\":3,\"assumedSellPriceKrw\":100"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("FORECAST_UNAVAILABLE"));
  }
}

package com.sunnytech.api.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunnytech.api.member.dto.MemberLoginResult;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:trade;MODE=MySQL;LOCK_TIMEOUT=20000",
      "spring.sql.init.mode=always",
      "spring.sql.init.schema-locations=classpath:db/trade-h2.sql,classpath:db/migration/V4__separate_admin_trading_status.sql,classpath:db/migration/V5__unique_unit_entry_event_account.sql",
      "sunnytech.security.allowed-origins=https://app.example.test"
    })
@ActiveProfiles("test")
@AutoConfigureMockMvc
class TradeIntegrationTest {
  private static final String PATH = "/api/v1/trades";
  private static final long USER = 11;
  private static final long TRADING = 21;
  private static final long BUSINESS = 22;

  @Autowired private JdbcTemplate db;
  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;

  @BeforeEach
  void seed() {
    for (String table :
        List.of("cash_entry", "unit_entry", "ledger_event", "trade", "holding", "account")) {
      db.update("DELETE FROM " + table);
    }
    db.update("UPDATE plant SET current_version = NULL");
    for (String table :
        List.of("plant_trading_status_history", "plant_price", "valuation", "plant", "member")) {
      db.update("DELETE FROM " + table);
    }
    db.update(
        "INSERT INTO member (id, email, role, status) VALUES (1, 'user@example.test', 'USER', 'ACTIVE')");
    db.update(
        "INSERT INTO account (id, member_id, kind, initial_cash_krw, balance_krw) VALUES (?, 1, 'USER', 100000, 100000)",
        USER);
    seedPlant(1, TRADING);
    db.update(
        "INSERT INTO account (id, plant_id, kind, initial_cash_krw, balance_krw) VALUES (?, 1, 'BUSINESS', 100000, 100000)",
        BUSINESS);
  }

  private void seedPlant(long plantId, long tradingAccountId) {
    db.update(
        """
        INSERT INTO plant (id, source_code, external_id, name, operation_status,
                           operation_start_date, operation_end_date, total_issued_units, issued_at)
        VALUES (?, 'test', ?, 'Test plant', 'ACTIVE', DATE '2000-01-01', DATE '2999-12-31',
                10, TIMESTAMP '2000-01-01 00:00:00')
        """,
        plantId,
        Long.toString(plantId));
    db.update(
        "INSERT INTO valuation (id, plant_id, valuation_status, analysis_status) VALUES (?, ?, 'SUCCESS', 'PENDING')",
        plantId,
        plantId);
    addPrice(plantId, "v1", 1_000);
    db.update(
        "INSERT INTO account (id, plant_id, kind, initial_cash_krw, balance_krw) VALUES (?, ?, 'TRADING', 1000, 1000)",
        tradingAccountId,
        plantId);
    db.update(
        "INSERT INTO holding (account_id, plant_id, quantity, acquisition_cost_krw) VALUES (?, ?, 10, 0)",
        tradingAccountId,
        plantId);
  }

  @Test
  void historyShowsOnlySuccessfulExecutionsAtTheirOriginalPrice() throws Exception {
    var buy =
        submit("BUY", 2, "v1", "buy")
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    addPrice("v2", 1_250);
    submit("BUY", 2, "v1", "buy").andExpect(status().isOk()).andExpect(content().json(buy));
    assertError(submit("BUY", 1, "v1", "stale"), 409, "PRICE_VERSION_MISMATCH");
    submit("REDEEM", 2, "v2", "redeem").andExpect(status().isCreated());

    mvc.perform(get(PATH).session(session(1, "USER")))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(20))
        .andExpect(jsonPath("$.totalElements").value(2))
        .andExpect(jsonPath("$.totalPages").value(1))
        .andExpect(jsonPath("$.hasNext").value(false))
        .andExpect(jsonPath("$.items.length()").value(2))
        .andExpect(jsonPath("$.items[0].tradeSeq").value(2))
        .andExpect(jsonPath("$.items[0].plantId").value(1))
        .andExpect(jsonPath("$.items[0].plantName").value("Test plant"))
        .andExpect(jsonPath("$.items[0].side").value("REDEEM"))
        .andExpect(jsonPath("$.items[0].quantity").value(2))
        .andExpect(jsonPath("$.items[0].unitPriceKrw").value(1_250))
        .andExpect(jsonPath("$.items[0].amountKrw").value(2_500))
        .andExpect(jsonPath("$.items[0].acquisitionCostKrw").value(2_000))
        .andExpect(jsonPath("$.items[0].realizedPnlKrw").value(500))
        .andExpect(jsonPath("$.items[0].priceVersion").value("v2"))
        .andExpect(jsonPath("$.items[1].tradeId").value(json.readTree(buy).get("tradeId").asLong()))
        .andExpect(jsonPath("$.items[1].side").value("BUY"))
        .andExpect(jsonPath("$.items[1].unitPriceKrw").value(1_000))
        .andExpect(jsonPath("$.items[1].priceVersion").value("v1"))
        .andExpect(jsonPath("$.items[1].realizedPnlKrw").value(org.hamcrest.Matchers.nullValue()))
        .andExpect(
            jsonPath("$.items[1].executedAt").value(json.readTree(buy).get("executedAt").asText()));
    assertThat(count("trade")).isEqualTo(2);
    assertThat(balance(USER)).isEqualTo(100_500);
    assertBalancedLedgers(2);

    mvc.perform(get(PATH).session(session(2, "USER")).param("memberId", "1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty())
        .andExpect(jsonPath("$.totalElements").value(0))
        .andExpect(jsonPath("$.totalPages").value(0))
        .andExpect(jsonPath("$.hasNext").value(false));
  }

  @Test
  void historyAppliesKstBoundariesAndPagesEqualTimestampsByDescendingId() throws Exception {
    seedPlant(2, 23);
    submit("BUY", 1, "v1", "first").andExpect(status().isCreated());
    submit("BUY", 1, "v1", "second").andExpect(status().isCreated());
    submit("REDEEM", 1, "v1", "redeem").andExpect(status().isCreated());
    submit("USER", 2, "BUY", 1, "v1", "other-plant").andExpect(status().isCreated());
    submit("BUY", 1, "v1", "end").andExpect(status().isCreated());
    db.update("UPDATE trade SET executed_at=TIMESTAMP '2026-12-02 15:00:00'");
    db.update("UPDATE trade SET executed_at=TIMESTAMP '2026-12-03 15:00:00' WHERE trade_seq=4");

    String path = PATH + "?plantId=1&side=BUY&from=2026-12-03&to=2026-12-04&size=1";
    mvc.perform(get(path).session(session(1, "USER")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(2))
        .andExpect(jsonPath("$.totalPages").value(2))
        .andExpect(jsonPath("$.hasNext").value(true))
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].tradeSeq").value(2))
        .andExpect(jsonPath("$.items[0].executedAt").value("2026-12-03T00:00:00+09:00"));
    mvc.perform(get(path).session(session(1, "USER")).param("page", "1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].tradeSeq").value(1))
        .andExpect(jsonPath("$.hasNext").value(false));
    mvc.perform(get(path).session(session(1, "USER")).param("page", "2"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty())
        .andExpect(jsonPath("$.totalElements").value(2));
    mvc.perform(get(PATH).session(session(1, "USER")).param("from", "2026-12-04"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.items[0].tradeSeq").value(4));
  }

  @Test
  void historyRequiresUserAndValidFilters() throws Exception {
    assertError(mvc.perform(get(PATH)), 401, "UNAUTHORIZED");
    assertError(mvc.perform(get(PATH).session(session(1, "ADMIN"))), 403, "FORBIDDEN");
    mvc.perform(head(PATH).session(session(1, "ADMIN"))).andExpect(status().isForbidden());
    for (String filters : List.of("from=2026-02-29", "from=2026-01-01&to=2026-01-01")) {
      assertError(
          mvc.perform(get(PATH + "?" + filters).session(session(1, "USER"))),
          400,
          "INVALID_PERIOD");
    }
    for (String filters :
        List.of(
            "side=SELL",
            "plantId=0",
            "plantId=1.1",
            "plantId=9007199254740992",
            "size=101",
            "page=-1")) {
      assertError(
          mvc.perform(get(PATH + "?" + filters).session(session(1, "USER"))),
          400,
          "INVALID_REQUEST");
    }
  }

  @Test
  void buyAndReplayAfterPriceUpdateReturnOriginalSnapshot() throws Exception {
    String original =
        submit("BUY", 2, "v1", "buy-1")
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.tradeId").isNumber())
            .andExpect(jsonPath("$.tradeSeq").value(1))
            .andExpect(jsonPath("$.plantId").value(1))
            .andExpect(jsonPath("$.side").value("BUY"))
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.executedAt").isString())
            .andExpect(jsonPath("$.quantity").value(2))
            .andExpect(jsonPath("$.unitPriceKrw").value(1_000))
            .andExpect(jsonPath("$.amountKrw").value(2_000))
            .andExpect(jsonPath("$.priceVersion").value("v1"))
            .andExpect(jsonPath("$.remainingCashKrw").value(98_000))
            .andExpect(jsonPath("$.holdingQuantity").value(2))
            .andExpect(jsonPath("$.acquisitionCostKrw").value(2_000))
            .andExpect(jsonPath("$.realizedPnlKrw").value(org.hamcrest.Matchers.nullValue()))
            .andReturn()
            .getResponse()
            .getContentAsString();
    addPrice("v2", 1_250);
    submit("BUY", 1, "v2", "buy-2").andExpect(status().isCreated());

    submit("BUY", 2, "v1", "buy-1").andExpect(status().isOk()).andExpect(content().json(original));
    assertError(submit("BUY", 3, "v1", "buy-1"), 409, "IDEMPOTENCY_KEY_CONFLICT");
    assertError(submit("BUY", 2, "v1", "new-key"), 409, "PRICE_VERSION_MISMATCH");
    assertThat(count("trade")).isEqualTo(2);
    assertThat(balance(USER)).isEqualTo(96_750);
    assertThat(balance(TRADING)).isEqualTo(4_250);
    assertThat(balance(BUSINESS)).isEqualTo(100_000);
    assertThat(quantity(USER)).isEqualTo(3);
    assertThat(quantity(TRADING)).isEqualTo(7);
    assertBalancedLedgers(2);
  }

  @Test
  void partialRedemptionRoundsAndFullRedemptionClearsRemainingCost() throws Exception {
    submit("BUY", 2, "v1", "buy-v1").andExpect(status().isCreated());
    addPrice("v2", 1_005);
    submit("BUY", 1, "v2", "buy-v2").andExpect(status().isCreated());
    addPrice("v3", 1_002);
    submit("REDEEM", 1, "v3", "redeem-part")
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.acquisitionCostKrw").value(1_002))
        .andExpect(jsonPath("$.realizedPnlKrw").value(0))
        .andExpect(jsonPath("$.holdingQuantity").value(2));
    assertThat(
            scalar("SELECT acquisition_cost_krw FROM holding WHERE account_id=11 AND plant_id=1"))
        .isEqualTo(2_003);
    submit("REDEEM", 2, "v3", "redeem-all")
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.acquisitionCostKrw").value(2_003))
        .andExpect(jsonPath("$.realizedPnlKrw").value(1))
        .andExpect(jsonPath("$.holdingQuantity").value(0));
    assertThat(
            scalar("SELECT acquisition_cost_krw FROM holding WHERE account_id=11 AND plant_id=1"))
        .isZero();
    assertThat(quantity(TRADING)).isEqualTo(10);
    assertThat(balance(USER)).isEqualTo(100_001);
    assertThat(balance(TRADING)).isEqualTo(999);
    assertBalancedLedgers(4);
  }

  @Test
  void strictlyUsesThePlantTradingAccountToFundRedemption() throws Exception {
    assertError(submit("REDEEM", 1, "v1", "redeem"), 409, "INSUFFICIENT_UNITS");
    submit("BUY", 2, "v1", "buy").andExpect(status().isCreated());
    addPrice("v2", 2_000);
    assertError(submit("REDEEM", 2, "v2", "recoverable"), 409, "INSUFFICIENT_REDEMPTION_FUNDS");
    assertThat(count("trade")).isOne();
    assertThat(balance(BUSINESS)).isEqualTo(100_000);
    assertThat(balance(TRADING)).isEqualTo(3_000);
    assertThat(balance(USER)).isEqualTo(98_000);
    assertThat(quantity(USER)).isEqualTo(2);
    assertThat(quantity(TRADING)).isEqualTo(8);
    assertBalancedLedgers(1);
  }

  @Test
  void enforcesSecurityAndInputConstraints() throws Exception {
    assertError(mvc.perform(post(PATH)), 401, "UNAUTHORIZED");
    assertError(submit("ADMIN", "BUY", 1, "v1", "admin"), 403, "FORBIDDEN");
    assertError(submit("BUY", 0, "v1", "qty"), 400, "INVALID_QUANTITY");
    assertError(submit("SELL", 1, "v1", "side"), 400, "INVALID_TRADE_SIDE");
    assertError(submit("BUY", 1, "v1", null), 400, "IDEMPOTENCY_KEY_REQUIRED");
    mvc.perform(
            options(PATH)
                .header("Origin", "https://app.example.test")
                .header("Access-Control-Request-Method", "POST")
                .header(
                    "Access-Control-Request-Headers",
                    "Content-Type, Idempotency-Key, X-CSRF-TOKEN"))
        .andExpect(status().isOk())
        .andExpect(header().string("Access-Control-Allow-Origin", "https://app.example.test"));
    assertThat(count("trade")).isZero();
  }

  @Test
  void insufficientBalanceDoesNotConsumeTheKeyAndExpiredPricesStopBothSides() throws Exception {
    db.update("UPDATE account SET balance_krw=999 WHERE id=?", USER);
    assertError(submit("BUY", 1, "v1", "retryable"), 409, "INSUFFICIENT_BALANCE");
    db.update("UPDATE account SET balance_krw=100000 WHERE id=?", USER);
    submit("BUY", 1, "v1", "retryable").andExpect(status().isCreated());
    db.update(
        "UPDATE plant_price SET valid_until_at=TIMESTAMP '2000-01-02 00:00:00' WHERE plant_id=1 AND version='v1'");
    assertError(submit("BUY", 1, "v1", "expire-buy"), 409, "PRICE_EXPIRED");
    assertError(submit("REDEEM", 1, "v1", "expire-redeem"), 409, "PRICE_EXPIRED");
    assertBalancedLedgers(1);
  }

  @Test
  void operationEndBlocksBuyingWhileSuspendedStillAllowsFundedRedemption() throws Exception {
    submit("BUY", 3, "v1", "purchase").andExpect(status().isCreated());
    db.update("UPDATE plant SET operation_end_date=DATE '2000-01-02' WHERE id=1");
    assertError(submit("BUY", 1, "v1", "ended-buy"), 409, "TRADING_SUSPENDED");
    submit("REDEEM", 1, "v1", "ended-redeem").andExpect(status().isCreated());
    db.update("UPDATE plant SET admin_trading_status='SUSPENDED' WHERE id=1");
    submit("REDEEM", 1, "v1", "suspended-redeem").andExpect(status().isCreated());
    db.update("UPDATE plant SET admin_trading_status='CLOSED' WHERE id=1");
    assertError(submit("REDEEM", 1, "v1", "closed-redeem"), 409, "TRADING_SUSPENDED");
    assertThat(quantity(USER)).isOne();
    assertBalancedLedgers(3);
  }

  @Test
  void adminSuspensionBlocksTheNextBuyButPermitsRedemption() throws Exception {
    String initialBuy =
        submit("BUY", 2, "v1", "first-buy")
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    mvc.perform(
            authenticated(patch("/api/v1/admin/plants/{plantId}/trading-status", 1), "ADMIN")
                .contentType("application/json")
                .content("{\"status\":\"SUSPENDED\",\"reason\":\"Scheduled maintenance\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("SUSPENDED"))
        .andExpect(jsonPath("$.priceVersion").value("v1"))
        .andExpect(jsonPath("$.buyable").value(false))
        .andExpect(jsonPath("$.redeemable").value(true));

    assertError(submit("BUY", 1, "v1", "new-buy"), 409, "TRADING_SUSPENDED");
    submit("REDEEM", 1, "v1", "funded-redemption").andExpect(status().isCreated());
    submit("BUY", 2, "v1", "first-buy")
        .andExpect(status().isOk())
        .andExpect(content().json(initialBuy));
    assertThat(count("trade")).isEqualTo(2);
    assertThat(count("plant_trading_status_history")).isOne();
    assertThat(quantity(USER)).isOne();
    assertBalancedLedgers(2);
  }

  @Test
  void simultaneousSameKeyRequestsOnlyDebitOnce() throws Exception {
    var responses = parallelSameKeyBuys(1, 1);
    assertThat(responses)
        .extracting(MockHttpServletResponse::getStatus)
        .containsExactlyInAnyOrder(201, 200);
    assertThat(json.readTree(responses.get(0).getContentAsString()))
        .isEqualTo(json.readTree(responses.get(1).getContentAsString()));
    assertThat(count("trade")).isOne();
    assertThat(balance(USER)).isEqualTo(99_000);
    assertThat(quantity(TRADING)).isEqualTo(9);
    assertBalancedLedgers(1);
  }

  @Test
  void concurrentSameKeyWithDifferentPlantsOnlyDebitsTheWinner() throws Exception {
    seedPlant(2, 23);

    var responses = parallelSameKeyBuys(1, 2);

    assertThat(responses)
        .extracting(MockHttpServletResponse::getStatus)
        .containsExactlyInAnyOrder(201, 409);
    var rejected =
        responses.stream()
            .filter(response -> response.getStatus() == 409)
            .findFirst()
            .orElseThrow();
    assertThat(json.readTree(rejected.getContentAsString()).path("code").asText())
        .isEqualTo("IDEMPOTENCY_KEY_CONFLICT");
    assertThat(count("trade")).isOne();
    assertThat(balance(USER)).isEqualTo(99_000);
    assertThat(balance(TRADING) + balance(23)).isEqualTo(3_000);
    assertThat(scalar("SELECT SUM(last_trade_seq) FROM plant")).isOne();
    assertThat(scalar("SELECT SUM(quantity) FROM holding WHERE account_id IN (21, 23)"))
        .isEqualTo(19);
    assertBalancedLedgers(1);
  }

  @Test
  void rejectsDuplicateUnitLedgerEntryForTheSameEventAndAccount() throws Exception {
    submit("BUY", 1, "v1", "buy").andExpect(status().isCreated());

    assertThatThrownBy(
            () ->
                db.update(
                    """
        INSERT INTO unit_entry (event_id, account_id, plant_id, delta_units, quantity_after)
        SELECT event_id, account_id, plant_id, delta_units, quantity_after
        FROM unit_entry WHERE account_id = ?
        """,
                    USER))
        .isInstanceOf(DuplicateKeyException.class);

    assertBalancedLedgers(1);
  }

  @Test
  void rollsBackAllWritesWhenTheSecondCashLegFails() throws Exception {
    db.execute(
        "ALTER TABLE cash_entry ADD CONSTRAINT test_reject_trading_credit CHECK (account_id <> 21)");
    try {
      assertError(submit("BUY", 2, "v1", "retry"), 500, "TRADE_PROCESSING_FAILED");
      assertThat(count("trade")).isZero();
      assertThat(count("ledger_event")).isZero();
      assertThat(count("cash_entry")).isZero();
      assertThat(count("unit_entry")).isZero();
      assertThat(scalar("SELECT last_trade_seq FROM plant WHERE id=1")).isZero();
      assertThat(balance(USER)).isEqualTo(100_000);
      assertThat(balance(TRADING)).isEqualTo(1_000);
      assertThat(quantity(TRADING)).isEqualTo(10);
      assertThat(scalar("SELECT COUNT(*) FROM holding WHERE account_id=11")).isZero();
    } finally {
      db.execute("ALTER TABLE cash_entry DROP CONSTRAINT test_reject_trading_credit");
    }
    submit("BUY", 2, "v1", "retry").andExpect(status().isCreated());
    assertBalancedLedgers(1);
  }

  @ParameterizedTest
  @ValueSource(ints = {10, 100})
  void concurrentOrdersCannotOversell(int stock) throws Exception {
    db.update("UPDATE plant SET total_issued_units=? WHERE id=1", stock);
    db.update("UPDATE holding SET quantity=? WHERE account_id=?", stock, TRADING);
    // Keep the customer solvent even after every available unit has been bought.
    db.update("UPDATE account SET initial_cash_krw=200000, balance_krw=200000 WHERE id=?", USER);
    var start = new CountDownLatch(1);
    var submissions = new ArrayList<Future<Integer>>();
    var executor = Executors.newFixedThreadPool(12);
    try {
      for (int order = 0; order < stock * 10; order++) {
        String key = "concurrent-" + order;
        submissions.add(
            executor.submit(
                () -> {
                  if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Concurrent order start timed out");
                  }
                  var response = submit("BUY", 1, "v1", key).andReturn().getResponse();
                  if (response.getStatus() == 409) {
                    assertThat(json.readTree(response.getContentAsString()).path("code").asText())
                        .isEqualTo("INSUFFICIENT_INVENTORY");
                  }
                  return response.getStatus();
                }));
      }
      start.countDown();
      var statuses = new ArrayList<Integer>();
      for (Future<Integer> submission : submissions) {
        statuses.add(submission.get(40, TimeUnit.SECONDS));
      }
      assertThat(statuses).containsOnly(201, 409).filteredOn(code -> code == 201).hasSize(stock);
    } finally {
      executor.shutdownNow();
    }
    assertThat(count("trade")).isEqualTo(stock);
    assertThat(quantity(TRADING)).isZero();
    assertThat(quantity(USER)).isEqualTo(stock);
    assertThat(balance(TRADING)).isEqualTo(1_000L + stock * 1_000L);
    assertThat(balance(USER)).isEqualTo(200_000L - stock * 1_000L);
    assertThat(scalar("SELECT last_trade_seq FROM plant WHERE id=1")).isEqualTo(stock);
    assertBalancedLedgers(stock);
  }

  private void addPrice(String version, long price) {
    addPrice(1, version, price);
  }

  private void addPrice(long plantId, String version, long price) {
    db.update(
        """
        INSERT INTO plant_price (plant_id, version, valuation_id, unit_price_krw,
                                 trading_status, change_reason, effective_at)
        VALUES (?, ?, ?, ?, 'ACTIVE', 'TEST', TIMESTAMP '2000-01-01 00:00:00')
        """,
        plantId,
        version,
        plantId,
        price);
    db.update("UPDATE plant SET current_version=? WHERE id=?", version, plantId);
  }

  private List<MockHttpServletResponse> parallelSameKeyBuys(long firstPlant, long secondPlant)
      throws Exception {
    var start = new CountDownLatch(1);
    var executor = Executors.newFixedThreadPool(2);
    try {
      var first = executor.submit(() -> buyAfterSignal(start, firstPlant));
      var second = executor.submit(() -> buyAfterSignal(start, secondPlant));
      start.countDown();
      return List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
    } finally {
      executor.shutdownNow();
    }
  }

  private MockHttpServletResponse buyAfterSignal(CountDownLatch start, long plantId)
      throws Exception {
    if (!start.await(10, TimeUnit.SECONDS)) {
      throw new IllegalStateException("Concurrent replay start timed out");
    }
    return submit("USER", plantId, "BUY", 1, "v1", "same-key").andReturn().getResponse();
  }

  private ResultActions submit(String side, long quantity, String version, String key)
      throws Exception {
    return submit("USER", side, quantity, version, key);
  }

  private ResultActions submit(String role, String side, long quantity, String version, String key)
      throws Exception {
    return submit(role, 1, side, quantity, version, key);
  }

  private ResultActions submit(
      String role, long plantId, String side, long quantity, String version, String key)
      throws Exception {
    var request =
        authenticated(post(PATH), role)
            .contentType("application/json")
            .content(
                """
            {"plantId":%d,"side":"%s","quantity":%d,"priceVersion":"%s"}
            """
                    .formatted(plantId, side, quantity, version));
    if (key != null) {
      request.header("Idempotency-Key", key);
    }
    return mvc.perform(request);
  }

  private MockHttpSession session(long memberId, String role) {
    var session = new MockHttpSession();
    var principal = new MemberLoginResult(memberId, "user@example.test", role);
    var auth =
        UsernamePasswordAuthenticationToken.authenticated(
            principal, null, AuthorityUtils.createAuthorityList("ROLE_" + role));
    session.setAttribute(
        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
        new SecurityContextImpl(auth));
    return session;
  }

  private MockHttpServletRequestBuilder authenticated(
      MockHttpServletRequestBuilder request, String role) throws Exception {
    var session = session(1, role);
    String csrfResponse =
        mvc.perform(get("/api/v1/csrf").session(session))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    var csrf = json.readTree(csrfResponse);
    return request
        .session(session)
        .header(csrf.path("headerName").asText(), csrf.path("token").asText());
  }

  private static void assertError(ResultActions result, int statusCode, String code)
      throws Exception {
    result.andExpect(status().is(statusCode)).andExpect(jsonPath("$.code").value(code));
  }

  private void assertBalancedLedgers(long trades) {
    assertThat(count("ledger_event")).isEqualTo(trades);
    assertThat(count("cash_entry")).isEqualTo(trades * 2);
    assertThat(count("unit_entry")).isEqualTo(trades * 2);
    assertThat(
            scalar(
                "SELECT COUNT(*) FROM (SELECT event_id FROM cash_entry GROUP BY event_id HAVING COUNT(*) <> 2 OR SUM(delta_krw) <> 0) violations"))
        .isZero();
    assertThat(
            scalar(
                "SELECT COUNT(*) FROM (SELECT event_id FROM unit_entry GROUP BY event_id HAVING COUNT(*) <> 2 OR SUM(delta_units) <> 0) violations"))
        .isZero();
  }

  private long count(String table) {
    return scalar("SELECT COUNT(*) FROM " + table);
  }

  private long balance(long account) {
    return db.queryForObject("SELECT balance_krw FROM account WHERE id=?", Long.class, account);
  }

  private long quantity(long account) {
    return db.queryForObject(
        "SELECT quantity FROM holding WHERE account_id=? AND plant_id=1", Long.class, account);
  }

  private long scalar(String query) {
    return db.queryForObject(query, Long.class);
  }
}

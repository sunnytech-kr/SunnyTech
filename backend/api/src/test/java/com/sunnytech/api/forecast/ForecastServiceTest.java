package com.sunnytech.api.forecast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sunnytech.api.forecast.repository.ForecastHistoryMapper;
import com.sunnytech.api.forecast.service.ForecastService;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;

class ForecastServiceTest {
  private static final OffsetDateTime CUTOFF = OffsetDateTime.parse("2026-02-02T09:00:00+09:00");
  private static final YearMonth START = YearMonth.of(2026, 2);
  private final ObjectMapper json = new ObjectMapper();
  private final ObjectNode response = json.createObjectNode();
  private final ObjectNode request = json.createObjectNode();
  private ForecastService service;
  private JdbcTemplate db;

  @BeforeEach
  void setup() throws Exception {
    var source =
        new DriverManagerDataSource("jdbc:h2:mem:history;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    db = new JdbcTemplate(source);
    db.execute("DROP ALL OBJECTS");
    db.execute("CREATE TABLE plant(id BIGINT, market_region VARCHAR(20))");
    db.execute("INSERT INTO plant VALUES (1,'JEJU')");
    db.execute(
        "CREATE TABLE generation_hourly(plant_id BIGINT,hour_at TIMESTAMP,generation_kwh DECIMAL,"
            + " data_status VARCHAR,received_at TIMESTAMP,published_at TIMESTAMP)");
    db.execute(
        "CREATE TABLE smp_hourly(market_region VARCHAR,hour_at TIMESTAMP,price_krw_per_kwh DECIMAL,"
            + " data_status VARCHAR,received_at TIMESTAMP,published_at TIMESTAMP)");
    db.execute(
        "CREATE TABLE rec_daily(market_region VARCHAR, trade_date DATE, average_price_krw"
            + " DECIMAL,trade_volume BIGINT,data_status VARCHAR,received_at TIMESTAMP,published_at"
            + " TIMESTAMP)");
    db.update(
        "INSERT INTO generation_hourly SELECT 1,DATEADD('HOUR',X,TIMESTAMP '2025-02-01"
            + " 00:00:00'),CASE WHEN X<336 THEN 1 ELSE 3 END,'COMPLETE','2025-03-01',NULL FROM"
            + " SYSTEM_RANGE(0,671)");
    db.update(
        "INSERT INTO smp_hourly SELECT 'JEJU',hour_at,CASE WHEN generation_kwh=1 THEN 100 ELSE 200"
            + " END,'COMPLETE',received_at,NULL FROM generation_hourly");
    db.update(
        "INSERT INTO rec_daily VALUES"
            + " ('NATIONAL','2025-02-01',60000,3,'COMPLETE','2025-03-01',NULL),"
            + " ('JEJU','2025-02-01',90000,10,'COMPLETE','2025-03-01',NULL),"
            + " ('NATIONAL','2025-02-15',70000,1,'COMPLETE','2025-03-01',NULL)");
    db.update(
        "INSERT INTO rec_daily SELECT 'NATIONAL',DATEADD('DAY',X,DATE '2025-02-01'),"
            + "NULL,0,'COMPLETE','2025-03-01',NULL FROM SYSTEM_RANGE(1,27) WHERE X<>14");
    var factory = new SqlSessionFactoryBean();
    factory.setDataSource(source);
    factory.setMapperLocations(new ClassPathResource("mapper/ForecastHistoryMapper.xml"));
    var mapper = new SqlSessionTemplate(factory.getObject()).getMapper(ForecastHistoryMapper.class);
    service =
        new ForecastService(
            mapper,
            new AiClient(new MockEnvironment(), json) {
              @Override
              public JsonNode post(String path, Object body) {
                assertThat(path).isEqualTo("/internal/v1/forecasts");
                request.setAll((ObjectNode) json.valueToTree(body));
                return response;
              }
            });
    response
        .put("plantId", 1)
        .put("asOf", CUTOFF.toString())
        .put("modelVersion", "seasonal-mean-v1");
    response.putObject("assumptions").put("generationModel", "HISTORICAL_SAME_MONTH_MEAN");
    response.putArray("warnings").add("MARKET_HISTORY_MONTHS:1/3");
    response
        .putArray("forecastMonths")
        .addObject()
        .put("month", "2026-02")
        .put("estimatedGenerationKwh", 1344)
        .put("estimatedSmpPriceKrwPerKwh", 175)
        .put("estimatedRecPriceKrwPerRec", 62500);
  }

  @Test
  void preservesPreviousForecastsAndRejectsMismatchedModelMetadata() {
    assertThat(ForecastService.generationModel("seasonal-baseline-v1"))
        .isEqualTo("PREVIOUS_YEAR_SAME_MONTH");
    loadTradingDays();
    response.put("modelVersion", "seasonal-baseline-v1");
    assertThatThrownBy(() -> service.forecast(1, CUTOFF, START, 1))
        .isInstanceOf(IllegalStateException.class);
  }

  private void loadTradingDays() {
    db.update("DELETE FROM rec_daily");
    for (int day : new int[] {4, 6, 11, 13, 18, 20, 25, 27}) {
      db.update(
          "INSERT INTO rec_daily VALUES ('NATIONAL',?,?,?,'COMPLETE','2025-03-01',NULL)",
          LocalDate.of(2025, 2, day),
          day == 4 ? 70000 : 60000,
          day == 4 ? 7 : 1);
    }
  }

  @Test
  void lunarNewYearMayBeAbsentButCannotReplaceARealSession() {
    loadTradingDays();
    db.update("UPDATE generation_hourly SET hour_at=DATEADD('YEAR',1,hour_at)");
    db.update("UPDATE smp_hourly SET hour_at=DATEADD('YEAR',1,hour_at)");
    db.update("UPDATE rec_daily SET trade_date=DATEADD('DAY',364,trade_date)");
    db.update("DELETE FROM rec_daily WHERE trade_date='2026-02-17'");
    var cutoff = CUTOFF.plusMonths(1);
    assertThat(service.history(1, cutoff)).hasSize(1);
    db.update(
        "INSERT INTO rec_daily VALUES"
            + " ('NATIONAL','2026-02-17',NULL,0,'COMPLETE','2026-03-01',NULL)");
    assertThat(service.history(1, cutoff)).hasSize(1);
    db.update("DELETE FROM rec_daily WHERE trade_date='2026-02-19'");
    assertThat(service.history(1, cutoff)).isEmpty();
  }

  @Test
  void forecastsFromAllEightTradingDaysWithVolumeWeightedRec() {
    loadTradingDays();
    service.forecast(1, CUTOFF, START, 1);
    assertThat(request.at("/marketHistory/0/recPriceKrwPerRec").decimalValue())
        .isEqualByComparingTo("65000");
    assertThat(request.at("/marketHistory/0/tradeVolume").asLong()).isEqualTo(14);
  }

  @Test
  void offScheduleRowCannotReplaceMissingThursday() {
    loadTradingDays();
    db.update("UPDATE rec_daily SET trade_date='2025-02-28' WHERE trade_date='2025-02-27'");
    assertThat(service.history(1, CUTOFF)).isEmpty();
  }

  @Test
  void rejectsUnpublishedOrInvalidTradingDay() {
    loadTradingDays();
    db.update("UPDATE rec_daily SET published_at='2026-02-03' WHERE trade_date='2025-02-27'");
    assertThat(service.history(1, CUTOFF)).isEmpty();
    db.update(
        "UPDATE rec_daily SET published_at=NULL, average_price_krw=NULL WHERE"
            + " trade_date='2025-02-27'");
    assertThat(service.history(1, CUTOFF)).isEmpty();
  }

  @Test
  void acceptsExplicitClosureButNeverInfersItFromMissingData() {
    loadTradingDays();
    db.update("DELETE FROM rec_daily WHERE trade_date='2025-02-27'");
    assertThat(service.history(1, CUTOFF)).isEmpty();
    db.update(
        "INSERT INTO rec_daily VALUES"
            + " ('NATIONAL','2025-02-27',NULL,0,'COMPLETE','2025-03-01',NULL)");
    assertThat(service.history(1, CUTOFF)).hasSize(1);
  }

  @Test
  void rejectsMissingOrUnpublishedRecDaysBeforeCallingAi() {
    db.update("UPDATE rec_daily SET published_at='2026-02-03' WHERE trade_date='2025-02-28'");
    assertThat(service.history(1, CUTOFF)).isEmpty();
    db.update("DELETE FROM rec_daily WHERE trade_date>'2025-02-01'");
    assertThatThrownBy(() -> service.forecast(1, CUTOFF, START, 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(request.isEmpty()).isTrue();
  }

  @Test
  void sendsWeightedCompleteMonthsOnly() {
    var result = service.forecast(1, CUTOFF, START, 1);
    assertThat(result.dataAsOf()).isEqualTo(LocalDate.of(2025, 2, 28));
    assertThat(result.warnings()).containsExactly("MARKET_HISTORY_MONTHS:1/3");
    JsonNode market = request.at("/marketHistory/0");
    assertThat(market.path("generationKwh").decimalValue()).isEqualByComparingTo("1344");
    assertThat(market.path("tradeVolume").decimalValue()).isEqualByComparingTo("4");
    assertThat(market.path("smpPriceKrwPerKwh").decimalValue()).isEqualByComparingTo("175");
    assertThat(market.path("recPriceKrwPerRec").decimalValue()).isEqualByComparingTo("62500");
  }

  @Test
  void excludesUnpublishedAndLateCorrections() {
    db.update("UPDATE smp_hourly SET published_at='2026-02-03' WHERE hour_at='2025-02-01'");
    assertThat(service.history(1, CUTOFF)).isEmpty();
    db.update("UPDATE smp_hourly SET published_at=NULL");
    db.update("UPDATE generation_hourly SET received_at='2026-02-03' WHERE hour_at='2025-02-01'");
    assertThatThrownBy(() -> service.forecast(1, CUTOFF, START, 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(request.isEmpty()).isTrue();
  }

  @Test
  void rejectsWrongForecastIdentityDuplicateMonthsAndInvalidValues() {
    response.put("plantId", 2);
    assertThatThrownBy(() -> service.forecast(1, CUTOFF, START, 1))
        .isInstanceOf(IllegalStateException.class);
    response.put("plantId", 1);
    ObjectNode row = (ObjectNode) response.at("/forecastMonths/0");
    response.withArray("forecastMonths").add(row.deepCopy());
    assertThatThrownBy(() -> service.forecast(1, CUTOFF, START, 2))
        .isInstanceOf(IllegalStateException.class);
    response.withArray("forecastMonths").remove(1);
    row.put("estimatedGenerationKwh", Double.NaN);
    assertThatThrownBy(() -> service.forecast(1, CUTOFF, START, 1))
        .isInstanceOf(IllegalStateException.class);
  }
}

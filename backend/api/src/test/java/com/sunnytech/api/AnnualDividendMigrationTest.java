package com.sunnytech.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class AnnualDividendMigrationTest {
  @Test
  void repairsOnlyCompletePublishedAndLatestForecastsOnce() {
    try (var source = new SingleConnectionDataSource("jdbc:h2:mem:backfill;MODE=MySQL", true)) {
      new ResourceDatabasePopulator(new ClassPathResource("db/issuance-h2.sql")).execute(source);
      var db = new JdbcTemplate(source);
      db.update(
          """
          INSERT INTO plant(id,source_code,external_id,name,rec_weight,monthly_cost_krw,
                            total_issued_units,issued_at)
          VALUES (1,'KOEN','1','solar',1.5,10,10,'2026-01-01')
          """);
      db.update(
          """
          INSERT INTO forecast(id,plant_id,as_of,data_as_of,start_month,horizon_months,
                               model_version,input_hash,inputs_json,assumptions_json)
          VALUES (1,1,'2026-01-01','2026-01-01','2026-01-01',12,'test','a','{}','{}')
          """);
      for (int i = 1; i <= 4; i++) {
        db.update(
            """
INSERT INTO valuation(id,plant_id,forecast_id,valuation_status,analysis_status,valued_at)
VALUES (?,1,1,'SUCCESS','NOT_REQUESTED','2026-01-01')
""",
            i);
      }
      db.update(
          "INSERT INTO plant_price VALUES (1,'v1',1,1000,'ACTIVE','ISSUE','2026-01-01',NULL)");
      db.update("UPDATE plant SET current_version='v1'");
      var migration =
          new ResourceDatabasePopulator(
              new ClassPathResource("db/migration/V8__backfill_annual_dividend.sql"));
      for (int i = 0; i < 12; i++) {
        db.update(
            "INSERT INTO forecast_month VALUES (1,?,?,74,10000)",
            LocalDate.of(2026, 1, 1).plusMonths(i),
            i == 0 ? 0 : 1);
      }
      db.update(
          "UPDATE forecast_month SET target_month='2027-01-01' WHERE target_month='2026-12-01'");
      migration.execute(source);
      assertEquals(
          0,
          db.queryForObject(
              "SELECT COUNT(annual_dividend_per_unit_krw) FROM valuation", Integer.class));
      db.update(
          "UPDATE forecast_month SET target_month='2026-12-01' WHERE target_month='2027-01-01'");
      migration.execute(source);
      db.update("UPDATE forecast_month SET generation_kwh=0");
      migration.execute(source);
      // Monthly floor((74 + 15 - 10) / 10) = 7 for 11 months, plus one loss month.
      assertEquals(
          Arrays.asList(77L, null, null, 77L),
          db.queryForList(
              "SELECT annual_dividend_per_unit_krw FROM valuation ORDER BY id", Long.class));
    }
  }
}

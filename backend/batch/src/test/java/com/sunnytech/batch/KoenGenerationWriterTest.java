package com.sunnytech.batch;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class KoenGenerationWriterTest {
  private JdbcTemplate jdbc;
  private KoenGenerationWriter writer;
  private final LocalDate day = LocalDate.of(2024, 1, 1);
  private final ArrayList<BigDecimal> values =
      new ArrayList<>(Collections.nCopies(24, BigDecimal.ZERO));

  @BeforeEach
  void setUp() {
    var db =
        new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    new ResourceDatabasePopulator(new ClassPathResource("db/koen-generation.sql")).execute(db);
    jdbc = new JdbcTemplate(db);
    jdbc.update(
        "INSERT INTO plant (id,source_code,external_id,name) VALUES (1,'KOEN','A:1','테스트 발전소')");
    writer = new KoenGenerationWriter(jdbc, new DataSourceTransactionManager(db));
  }

  @Test
  void replayKeepsTotalAndZeroIsDifferentFromMissing() {
    values.set(1, null);
    values.set(23, new BigDecimal("5.125"));
    for (int i = 0; i < 2; i++) {
      writer.save(1, "A", "1", day, values);
      assertEquals(
          24, jdbc.queryForObject("SELECT COUNT(*) FROM generation_hourly", Integer.class));
      assertEquals(i + 1, jdbc.queryForObject("SELECT COUNT(*) FROM operation_log", Integer.class));
      assertEquals(
          0,
          new BigDecimal("5.125")
              .compareTo(
                  jdbc.queryForObject(
                      "SELECT SUM(generation_kwh) FROM generation_hourly", BigDecimal.class)));
      assertEquals(
          1,
          jdbc.queryForObject(
              "SELECT COUNT(*) FROM generation_hourly WHERE generation_kwh IS NULL AND"
                  + " data_status='UNAVAILABLE'",
              Integer.class));
    }
    values.set(1, BigDecimal.ZERO);
    writer.save(1, "A", "1", day, values);
    assertEquals(24, jdbc.queryForObject("SELECT COUNT(*) FROM generation_hourly", Integer.class));
    assertEquals(
        1,
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM generation_hourly WHERE hour_at='2024-01-01 01:00:00' AND"
                + " generation_kwh=0 AND data_status='COMPLETE'",
            Integer.class));
  }

  @Test
  void partialReplayPreservesMeasurementsAndAcceptsRealCorrections() {
    values.set(1, new BigDecimal("5.125"));
    writer.save(1, "A", "1", day, values);
    values.set(0, null);
    values.set(1, null);
    values.set(2, BigDecimal.TEN);
    writer.save(1, "A", "1", day, values);

    assertEquals(
        23,
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM generation_hourly WHERE data_status='COMPLETE' AND"
                + " import_log_id=1 AND generation_kwh IS NOT NULL",
            Integer.class));
    assertEquals(
        0,
        new BigDecimal("15.125")
            .compareTo(
                jdbc.queryForObject(
                    "SELECT SUM(generation_kwh) FROM generation_hourly", BigDecimal.class)));
  }

  @Test
  void rejectsUnknownMappingAndRollsBackPartialWrite() {
    assertThrows(IllegalArgumentException.class, () -> writer.save(1, "B", "1", day, values));
    jdbc.update("ALTER TABLE generation_hourly ADD CHECK (generation_kwh < 100)");
    values.set(23, new BigDecimal("101"));
    assertThrows(
        org.springframework.dao.DataIntegrityViolationException.class,
        () -> writer.save(1, "A", "1", day, values));
    for (String table : new String[] {"operation_log", "generation_hourly"}) {
      assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class));
    }
  }
}

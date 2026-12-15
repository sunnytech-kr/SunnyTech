package com.sunnytech.batch;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class ImportQueueTest {
  @TempDir Path dir;
  JdbcTemplate db;
  ImportQueueRunner worker;

  @BeforeEach
  void setup() {
    var ds =
        new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    new ResourceDatabasePopulator(new ClassPathResource("db/imports.sql")).execute(ds);
    db = new JdbcTemplate(ds);
    var env = new StandardEnvironment();
    Map<String, Object> props = new HashMap<>();
    for (String s : List.of("generation", "smp", "rec"))
      props.put("imports.files." + s + ".sample", dir.resolve(s).toString());
    env.getPropertySources().addFirst(new MapPropertySource("test", props));
    worker = new ImportQueueRunner(db, new DataSourceTransactionManager(ds), env);
  }

  void run(String source, String input, String status) throws Exception {
    Files.writeString(dir.resolve(source.toLowerCase(Locale.ROOT)), input);
    db.update(
        """
INSERT INTO operation_log(operation_type,data_source,mode,from_date,to_date,active_range_key,request_json,status)
VALUES ('DATA_IMPORT',?,'MANUAL','2024-01-01','2024-01-02','active',?,'QUEUED')
""",
        source,
        "{\"importMethod\":\"FILE\",\"fileId\":\"sample\"}");
    assertTrue(worker.processNext());
    assertFalse(worker.processNext());
    var row =
        db.queryForMap(
            "SELECT status,failure_code,active_range_key FROM operation_log ORDER BY id DESC LIMIT"
                + " 1");
    assertEquals(status, row.get("status"), row.toString());
    assertNull(row.get("active_range_key"));
  }

  int count(String field) throws Exception {
    var json = new ObjectMapper();
    var node =
        json.readTree(
            db.queryForObject(
                "SELECT result_json FROM operation_log ORDER BY id DESC LIMIT 1", String.class));
    if (node.isTextual()) node = json.readTree(node.asText());
    return node.get(field).intValue();
  }

  @Test
  void confirmedNonTradingDayCountsAsCompleteWithoutInventingAPrice() throws Exception {
    run("REC", ImportJob.Source.REC.header + "\nNATIONAL,2024-01-01,,0", "COMPLETED");
    assertEquals(
        1,
        db.queryForObject(
            "SELECT COUNT(*) FROM rec_daily WHERE trade_volume=0 AND average_price_krw IS NULL"
                + " AND data_status='COMPLETE'",
            Integer.class));
  }

  @Test
  void recReplayCorrectionAndMissing() throws Exception {
    String header = ImportJob.Source.REC.header + "\nNATIONAL,2024-01-01,";
    run("REC", header + "70000,3", "COMPLETED");
    assertEquals(1, count("insertedRecords"));
    run("REC", header + "70000.0,3", "COMPLETED");
    assertEquals(1, count("skippedRecords"));
    run("REC", header + "72000,4", "COMPLETED");
    assertEquals(1, count("updatedRecords"));
    run("REC", header + "72000,", "PARTIAL_FAILED");
    assertEquals(1, count("failedRecords"));
    assertEquals(
        72000, db.queryForObject("SELECT average_price_krw FROM rec_daily", Integer.class));
  }

  String hours(ImportJob.Source source, String scope, int hours) {
    StringBuilder data = new StringBuilder(source.header + "\n");
    for (int h = 0; h < hours; h++)
      data.append(scope)
          .append(",")
          .append(LocalDate.parse("2024-01-01").atTime(h, 0))
          .append(",")
          .append(h == 1 ? "" : String.valueOf(h))
          .append("\n");
    return data.toString();
  }

  @Test
  void generationZeroIsNotMissing() throws Exception {
    db.update("INSERT INTO plant(source_code,external_id,name) VALUES ('KOEN','A:1','one')");
    var csv = hours(ImportJob.Source.GENERATION, "A:1", 24);
    run("GENERATION", csv, "COMPLETED");
    assertEquals(24, count("insertedRecords"));
    run("GENERATION", csv, "COMPLETED");
    assertEquals(24, count("skippedRecords"));
    assertEquals(
        1,
        db.queryForObject(
            "SELECT COUNT(*) FROM generation_hourly WHERE generation_kwh IS NULL AND"
                + " data_status='UNAVAILABLE'",
            Integer.class));
    assertEquals(
        1,
        db.queryForObject(
            "SELECT COUNT(*) FROM generation_hourly WHERE generation_kwh=0 AND"
                + " data_status='COMPLETE'",
            Integer.class));
  }

  @Test
  void smpValidatedBeforeWriting() throws Exception {
    var csv = hours(ImportJob.Source.SMP, "MAINLAND", 24);
    run("SMP", csv + "MAINLAND,2024-01-01T00:00,1", "FAILED");
    run("SMP", hours(ImportJob.Source.SMP, "MAINLAND", 23), "FAILED");
    run("SMP", csv.replace("priceKrwPerKwh", "priceKrwPerMwh"), "FAILED");
    assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM smp_hourly", Integer.class));
    run("SMP", csv, "COMPLETED");
    assertEquals(24, count("insertedRecords"));
  }

  @Test
  void rollsBackRowsIfDatabaseRejectsARecord() throws Exception {
    db.execute("ALTER TABLE smp_hourly ADD CONSTRAINT price_limit CHECK (price_krw_per_kwh < 12)");
    run("SMP", hours(ImportJob.Source.SMP, "MAINLAND", 24), "FAILED");
    assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM smp_hourly", Integer.class));
  }

  @Test
  void leavesOtherJobsAlone() throws Exception {
    db.update(
        "INSERT INTO operation_log(operation_type,status) VALUES ('SETTLEMENT_RUN','QUEUED')");
    assertFalse(worker.processNext());
  }
}

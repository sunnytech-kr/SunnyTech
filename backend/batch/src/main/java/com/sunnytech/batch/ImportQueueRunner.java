package com.sunnytech.batch;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnProperty(name = "imports.run.enabled", havingValue = "true")
class ImportQueueRunner implements ApplicationRunner {
  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final ImportSourceReader reader;
  private final ImportDataWriter writer;
  private final ObjectMapper json = new ObjectMapper();

  ImportQueueRunner(JdbcTemplate db, PlatformTransactionManager manager, Environment env) {
    this.db = db;
    this.tx = new TransactionTemplate(manager);
    this.reader = new ImportSourceReader(env, db);
    this.writer = new ImportDataWriter(db);
  }

  private static LocalDateTime utc() {
    return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
  }

  @Override
  public void run(ApplicationArguments args) throws InterruptedException {
    // Bound each scheduled invocation. Remote I/O never holds the queue transaction open.
    for (int i = 0; i < 10; i++) {
      if (!processNext()) break;
    }
  }

  private ImportJob claim() {
    return tx.execute(
        ignored -> {
          var jobs =
              db.query(
                  """
                  SELECT id,data_source,from_date,to_date,request_json FROM operation_log
                  WHERE operation_type='DATA_IMPORT' AND status='QUEUED'
                  ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED
                  """,
                  (rs, n) ->
                      new ImportJob(
                          rs.getLong(1),
                          ImportJob.Source.valueOf(rs.getString(2)),
                          rs.getObject(3, LocalDate.class),
                          rs.getObject(4, LocalDate.class),
                          rs.getString(5)));
          if (jobs.isEmpty()) return null;
          var job = jobs.get(0);
          db.update(
              "UPDATE operation_log SET status='PROCESSING',started_at=? WHERE id=?",
              utc(),
              job.id());
          return job;
        });
  }

  boolean processNext() throws InterruptedException {
    var job = claim();
    if (job == null) return false;
    try {
      var records = reader.read(job);
      tx.executeWithoutResult(
          ignored -> {
            var counts = writer.store(job, records);
            boolean partial = counts.failedRecords() > 0;
            finish(
                job,
                partial ? "PARTIAL_FAILED" : "COMPLETED",
                partial ? "INCOMPLETE_SOURCE" : null,
                counts);
          });
    } catch (InterruptedException e) {
      fail(job, "INTERRUPTED");
      Thread.currentThread().interrupt();
      throw e;
    } catch (KpxRecClient.KeyRejected e) {
      fail(job, "KPX_KEY_REJECTED");
    } catch (IOException e) {
      fail(job, "DATA_UNAVAILABLE");
    } catch (IllegalArgumentException | java.time.DateTimeException | ArithmeticException e) {
      fail(job, "INVALID_SOURCE_DATA");
    } catch (RuntimeException e) {
      fail(job, "INTERNAL_SERVER_ERROR");
    }
    return true;
  }

  private void fail(ImportJob job, String code) {
    finish(job, "FAILED", code, new ImportDataWriter.Counts(0, 0, 0, 0, 0));
  }

  private void finish(ImportJob job, String status, String code, ImportDataWriter.Counts counts) {
    try {
      int changed =
          db.update(
              """
UPDATE operation_log SET status=?,failure_code=?,result_json=?,completed_at=?,active_range_key=NULL
WHERE id=? AND operation_type='DATA_IMPORT' AND status='PROCESSING'
""",
              status,
              code,
              json.writeValueAsString(counts),
              utc(),
              job.id());
      if (changed != 1) throw new IllegalStateException("Lost import claim");
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }
}

package com.sunnytech.batch;

import com.sunnytech.batch.ImportJob.Key;
import com.sunnytech.batch.ImportJob.Value;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

final class ImportDataWriter {
  private final JdbcTemplate db;

  ImportDataWriter(JdbcTemplate db) {
    this.db = db;
  }

  record Counts(
      long insertedRecords,
      long updatedRecords,
      long skippedRecords,
      long failedRecords,
      long totalRecords) {}

  private record Existing(long id, Value value) {}

  private record Layout(String table, String scope, String time, String price, String code) {}

  private static Layout layout(ImportJob.Source source) {
    return switch (source) {
      case GENERATION ->
          new Layout("generation_hourly", "plant_id", "hour_at", "generation_kwh", "KOEN");
      case SMP -> new Layout("smp_hourly", "market_region", "hour_at", "price_krw_per_kwh", "KPX");
      case REC ->
          new Layout("rec_daily", "market_region", "trade_date", "average_price_krw", "KPX");
    };
  }

  // Called inside the same transaction that publishes the terminal job status.
  Counts store(ImportJob job, Map<Key, Value> records) {
    Layout l = layout(job.source());
    boolean rec = job.source() == ImportJob.Source.REC;
    var now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
    Map<String, Object> scopes = new TreeMap<>();
    records.keySet().forEach(k -> scopes.put(k.scope(), k.scope()));
    if (job.source() == ImportJob.Source.GENERATION) {
      for (String scope : scopes.keySet()) {
        var ids =
            db.queryForList(
                "SELECT id FROM plant WHERE source_code='KOEN' AND external_id=? FOR UPDATE",
                Long.class,
                scope);
        if (ids.size() != 1) throw new IllegalArgumentException("Unknown generator");
        scopes.put(scope, ids.get(0));
      }
    }
    Map<Key, Existing> previous = new HashMap<>();
    // Only fixed identifiers from the source enum are interpolated.
    String select =
        "SELECT id,"
            + l.time()
            + ","
            + l.price()
            + ",data_status"
            + (rec ? ",trade_volume" : "")
            + " FROM "
            + l.table()
            + " WHERE "
            + l.scope()
            + "=? AND "
            + l.time()
            + ">=? AND "
            + l.time()
            + "<? FOR UPDATE";
    scopes.forEach(
        (scope, id) ->
            db.query(
                select,
                rs -> {
                  LocalDateTime time =
                      rec
                          ? rs.getObject(2, LocalDate.class).atStartOfDay()
                          : rs.getObject(2, LocalDateTime.class);
                  var value =
                      new Value(
                          rs.getBigDecimal(3),
                          rec ? rs.getObject(5, Long.class) : null,
                          rs.getString(4));
                  previous.put(new Key(scope, time), new Existing(rs.getLong(1), value));
                },
                id,
                job.from(),
                job.to()));
    var inserts = new ArrayList<Object[]>();
    var updates = new ArrayList<Object[]>();
    int skipped = 0, failed = 0;
    for (var entry : records.entrySet()) {
      var key = entry.getKey();
      var value = entry.getValue();
      var old = previous.get(key);
      // An incomplete re-import must not destroy an existing measurement.
      if (!value.status().equals("COMPLETE")
          && old != null
          && old.value().status().equals("COMPLETE")) {
        failed++;
        continue;
      }
      if (old != null && value.same(old.value())) {
        skipped++;
        continue;
      }
      List<Object> args = new ArrayList<>();
      args.add(job.id());
      args.add(value.price());
      if (rec) args.add(value.volume());
      args.add(value.status());
      args.add(l.code());
      args.add(now);
      args.add(now);
      if (old == null) {
        args.add(scopes.get(key.scope()));
        args.add(rec ? key.time().toLocalDate() : key.time());
        inserts.add(args.toArray());
      } else {
        args.add(old.id());
        updates.add(args.toArray());
      }
    }
    String insert =
        "INSERT INTO "
            + l.table()
            + " (import_log_id,"
            + l.price()
            + (rec ? ",trade_volume" : "")
            + ",data_status,source_code,received_at,updated_at,"
            + l.scope()
            + ","
            + l.time()
            + ") VALUES ("
            + (rec ? "?," : "")
            + "?,?,?,?,?,?,?,?)";
    String update =
        "UPDATE "
            + l.table()
            + " SET import_log_id=?,"
            + l.price()
            + "=?"
            + (rec ? ",trade_volume=?" : "")
            + ",data_status=?,source_code=?,received_at=?,updated_at=? WHERE id=?";
    write(insert, inserts);
    write(update, updates);
    return new Counts(inserts.size(), updates.size(), skipped, failed, records.size());
  }

  private void write(String sql, List<Object[]> args) {
    for (int i = 0; i < args.size(); i += 500)
      db.batchUpdate(sql, args.subList(i, Math.min(i + 500, args.size())));
  }
}

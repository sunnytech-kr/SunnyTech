package com.sunnytech.batch;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Stores one registered KOEN generator unit as one SunnyTech plant. */
@Service
public class KoenGenerationWriter {
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transaction;

  public KoenGenerationWriter(JdbcTemplate jdbc, PlatformTransactionManager manager) {
    this.jdbc = jdbc;
    this.transaction = new TransactionTemplate(manager);
  }

  public void save(
      long plantId, String plantCode, String unitCode, LocalDate day, List<BigDecimal> kwh) {
    var received = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
    if (kwh.size() != 24 || !day.isBefore(received.toLocalDate())) {
      throw new IllegalArgumentException("종료된 한국시간 날짜의 24개 시간값이 필요합니다.");
    }
    for (BigDecimal value : kwh) {
      if (value != null
          && (value.signum() < 0 || value.setScale(9, RoundingMode.UNNECESSARY).precision() > 24)) {
        throw new IllegalArgumentException("저장 범위를 벗어난 시간 발전량입니다.");
      }
    }
    if (plantCode.isBlank()
        || unitCode.isBlank()
        || plantCode.contains(":")
        || unitCode.contains(":")) {
      throw new IllegalArgumentException("발전소 코드와 호기 코드를 확인하세요.");
    }
    String externalId = plantCode + ":" + unitCode;
    transaction.executeWithoutResult(
        tx -> {
          // Serialize replays and corrections for this plant, including previously unseen hours.
          var mappings =
              jdbc.queryForList(
                  "SELECT external_id FROM plant WHERE id=? AND source_code='KOEN' FOR UPDATE",
                  String.class,
                  plantId);
          if (!mappings.equals(List.of(externalId))) {
            throw new IllegalArgumentException("등록한 발전소의 외부 ID와 원천의 발전소·호기가 일치하지 않습니다.");
          }
          long job =
              insert(
                  """
INSERT INTO operation_log(operation_type,data_source,mode,from_date,to_date,status,requested_at,started_at)
VALUES ('IMPORT_GENERATION','KOEN','API',?,?,'RUNNING',?,?)
""",
                  day,
                  day,
                  received,
                  received);
          int added = 0;
          int corrected = 0;
          for (int hour = 0; hour < 24; hour++) {
            var start = day.atTime(hour, 0);
            BigDecimal value = kwh.get(hour);
            var rows =
                jdbc.query(
                    "SELECT id,generation_kwh FROM generation_hourly WHERE plant_id=? AND"
                        + " hour_at=?",
                    (rs, n) -> new Previous(rs.getLong(1), rs.getBigDecimal(2)),
                    plantId,
                    start);
            String status = value == null ? "UNAVAILABLE" : "COMPLETE";
            if (rows.isEmpty()) {
              jdbc.update(
                  """
                  INSERT INTO generation_hourly(plant_id,import_log_id,hour_at,generation_kwh,
                    source_code,data_status,received_at,updated_at)
                  VALUES (?,?,?,?,'KOEN',?,?,?)
                  """,
                  plantId,
                  job,
                  start,
                  value,
                  status,
                  received,
                  received);
              added++;
            } else {
              var previous = rows.get(0);
              // Missing hours are not corrections, even when the old reading was zero.
              if (value == null || previous.matches(value)) continue;
              jdbc.update(
                  """
                  UPDATE generation_hourly SET import_log_id=?,generation_kwh=?,data_status=?,
                    received_at=?,updated_at=? WHERE id=?
                  """,
                  job,
                  value,
                  status,
                  received,
                  received,
                  previous.id());
              corrected++;
            }
          }
          jdbc.update(
              """
UPDATE operation_log SET status='COMPLETED',completed_at=?,
  result_json=JSON_OBJECT('total',24,'added',?,'updated',?,'skipped',?,'failed',0) WHERE id=?
""",
              LocalDateTime.now(ZoneId.of("Asia/Seoul")),
              added,
              corrected,
              24 - added - corrected,
              job);
        });
  }

  private record Previous(long id, BigDecimal value) {
    boolean matches(BigDecimal next) {
      return value != null && value.compareTo(next) == 0;
    }
  }

  private long insert(String sql, Object... arguments) {
    var keys = new GeneratedKeyHolder();
    jdbc.update(
        connection -> {
          PreparedStatement statement =
              connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
          for (int i = 0; i < arguments.length; i++) statement.setObject(i + 1, arguments[i]);
          return statement;
        },
        keys);
    return keys.getKey().longValue();
  }
}

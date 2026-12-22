package com.sunnytech.api.generation.schedule.repository;

import java.time.LocalDate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class GenerationRefreshRepository {
  private final JdbcTemplate jdbc;

  public GenerationRefreshRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public record Month(long plantId, LocalDate start) {}

  public long pending() {
    return jdbc.queryForObject("SELECT COUNT(*) FROM generation_dirty", Long.class);
  }

  public Month lockNext() {
    return jdbc.query(
        """
        SELECT plant_id, month_at FROM generation_dirty
        ORDER BY queued_at, plant_id, month_at LIMIT 1 FOR UPDATE SKIP LOCKED
        """,
        rs -> rs.next() ? new Month(rs.getLong(1), rs.getObject(2, LocalDate.class)) : null);
  }

  public void refresh(Month month) {
    long id = month.plantId();
    LocalDate start = month.start();
    LocalDate end = start.plusMonths(1);
    jdbc.update(
        "DELETE FROM generation_daily WHERE plant_id=? AND day_at>=? AND day_at<?", id, start, end);
    jdbc.update(
        """
        INSERT INTO generation_daily (plant_id, day_at, latest, hours_known, kwh)
        SELECT plant_id, DATE(hour_at), MAX(hour_at), COUNT(*), SUM(generation_kwh)
        FROM generation_hourly
        WHERE plant_id=? AND hour_at>=? AND hour_at<?
          AND data_status='COMPLETE' AND generation_kwh IS NOT NULL
        GROUP BY plant_id, DATE(hour_at)
        """,
        id,
        start,
        end);
    jdbc.update("DELETE FROM generation_monthly WHERE plant_id=? AND month_at=?", id, start);
    jdbc.update(
        """
        INSERT INTO generation_monthly (plant_id, month_at, latest, hours_known, kwh)
        SELECT plant_id, ?, MAX(latest), SUM(hours_known), SUM(kwh)
        FROM generation_daily WHERE plant_id=? AND day_at>=? AND day_at<?
        GROUP BY plant_id
        """,
        start,
        id,
        start,
        end);
    jdbc.update("DELETE FROM generation_dirty WHERE plant_id=? AND month_at=?", id, start);
  }

  public void defer(Month month) {
    jdbc.update(
        "UPDATE generation_dirty SET queued_at=CURRENT_TIMESTAMP(6) WHERE plant_id=? AND month_at=?",
        month.plantId(),
        month.start());
  }
}

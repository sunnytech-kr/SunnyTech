-- Disposable MySQL 8.4 experiment only. All boundaries are KST dates.
CREATE TABLE IF NOT EXISTS generation_daily_perf (
    plant_id BIGINT NOT NULL,
    day_at DATE NOT NULL,
    latest DATETIME NOT NULL,
    hours_known BIGINT NOT NULL,
    kwh DECIMAL(34,9) NOT NULL,
    PRIMARY KEY (plant_id, day_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS generation_monthly_perf (
    plant_id BIGINT NOT NULL,
    month_at DATE NOT NULL,
    latest DATETIME NOT NULL,
    hours_known BIGINT NOT NULL,
    kwh DECIMAL(34,9) NOT NULL,
    PRIMARY KEY (plant_id, month_at)
) ENGINE=InnoDB;

DROP PROCEDURE IF EXISTS refresh_generation_perf;
DELIMITER //
CREATE PROCEDURE refresh_generation_perf(IN p_start DATE, IN p_end DATE)
BEGIN
    DECLARE from_month DATE;
    DECLARE until_month DATE;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    IF p_start IS NULL OR p_end IS NULL OR p_start >= p_end THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Expected a nonempty date interval';
    END IF;
    -- Rebuild whole months intersecting [p_start,p_end), including deleted buckets.
    SET from_month = DATE_FORMAT(p_start, '%Y-%m-01');
    SET until_month = DATE_ADD(LAST_DAY(DATE_SUB(p_end, INTERVAL 1 DAY)), INTERVAL 1 DAY);

    START TRANSACTION;
    DELETE FROM generation_daily_perf WHERE day_at >= from_month AND day_at < until_month;
    INSERT INTO generation_daily_perf (plant_id,day_at,latest,hours_known,kwh)
    SELECT plant_id, DATE(hour_at), MAX(hour_at), COUNT(*), SUM(generation_kwh)
    FROM generation_hourly
    WHERE hour_at >= from_month AND hour_at < until_month
      AND data_status = 'COMPLETE' AND generation_kwh IS NOT NULL
    GROUP BY plant_id, DATE(hour_at);

    DELETE FROM generation_monthly_perf WHERE month_at >= from_month AND month_at < until_month;
    INSERT INTO generation_monthly_perf (plant_id,month_at,latest,hours_known,kwh)
    SELECT plant_id, DATE_FORMAT(day_at, '%Y-%m-01'), MAX(latest), SUM(hours_known), SUM(kwh)
    FROM generation_daily_perf
    WHERE day_at >= from_month AND day_at < until_month
    GROUP BY plant_id, DATE_FORMAT(day_at, '%Y-%m-01');
    COMMIT;
END//
DELIMITER ;

CALL refresh_generation_perf('2025-01-01','2026-01-01');

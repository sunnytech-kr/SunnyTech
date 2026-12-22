-- Keep V13 INSERT and DELETE unchanged. Install the new UPDATE trigger before
-- dropping the old one so independently committed DDL leaves no tracking gap.
DELIMITER $$

CREATE TRIGGER generation_update_dirty_v2 AFTER UPDATE ON generation_hourly
FOR EACH ROW
BEGIN
    -- Typical corrections keep the same timestamp, plant and status.
    IF OLD.plant_id = NEW.plant_id AND OLD.hour_at = NEW.hour_at
        AND OLD.data_status = NEW.data_status THEN
        IF NEW.data_status = 'COMPLETE' AND NOT (OLD.generation_kwh <=> NEW.generation_kwh) THEN
            INSERT INTO generation_dirty (plant_id, month_at)
            VALUES (NEW.plant_id, DATE_FORMAT(NEW.hour_at, '%Y-%m-01'))
            ON DUPLICATE KEY UPDATE queued_at=queued_at;
        END IF;
    ELSE
        IF OLD.data_status = 'COMPLETE' AND OLD.generation_kwh IS NOT NULL THEN
            INSERT INTO generation_dirty (plant_id, month_at)
            VALUES (OLD.plant_id, DATE_FORMAT(OLD.hour_at, '%Y-%m-01'))
            ON DUPLICATE KEY UPDATE queued_at=queued_at;
        END IF;
        -- A valid old reading already marked this bucket unless the key moved.
        IF NEW.data_status = 'COMPLETE' AND NEW.generation_kwh IS NOT NULL
            AND (OLD.data_status <> 'COMPLETE' OR OLD.generation_kwh IS NULL
                OR OLD.plant_id <> NEW.plant_id
                OR EXTRACT(YEAR_MONTH FROM OLD.hour_at) <> EXTRACT(YEAR_MONTH FROM NEW.hour_at)) THEN
            INSERT INTO generation_dirty (plant_id, month_at)
            VALUES (NEW.plant_id, DATE_FORMAT(NEW.hour_at, '%Y-%m-01'))
            ON DUPLICATE KEY UPDATE queued_at=queued_at;
        END IF;
    END IF;
END$$

DELIMITER ;

DROP TRIGGER generation_update_dirty;

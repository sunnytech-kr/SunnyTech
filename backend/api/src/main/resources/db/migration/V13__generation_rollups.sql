-- All bucket boundaries use the KST wall clock already stored in hour_at.
CREATE TABLE generation_daily (
    plant_id BIGINT NOT NULL,
    day_at DATE NOT NULL,
    latest DATETIME NOT NULL,
    hours_known BIGINT NOT NULL,
    kwh DECIMAL(34,9) NOT NULL,
    PRIMARY KEY (plant_id, day_at)
) ENGINE=InnoDB;

CREATE TABLE generation_monthly (
    plant_id BIGINT NOT NULL,
    month_at DATE NOT NULL,
    latest DATETIME NOT NULL,
    hours_known BIGINT NOT NULL,
    kwh DECIMAL(34,9) NOT NULL,
    PRIMARY KEY (plant_id, month_at)
) ENGINE=InnoDB;

CREATE TABLE generation_dirty (
    plant_id BIGINT NOT NULL,
    month_at DATE NOT NULL,
    queued_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (plant_id, month_at),
    INDEX generation_dirty_fifo (queued_at, plant_id, month_at)
) ENGINE=InnoDB;

-- Keep the original queue position on duplicate. The upsert also synchronizes
-- concurrent writers with the worker holding the corresponding queue row.
CREATE TRIGGER generation_insert_dirty AFTER INSERT ON generation_hourly
FOR EACH ROW
INSERT INTO generation_dirty (plant_id, month_at)
VALUES (NEW.plant_id, DATE_FORMAT(NEW.hour_at, '%Y-%m-01'))
ON DUPLICATE KEY UPDATE queued_at=queued_at;

CREATE TRIGGER generation_delete_dirty AFTER DELETE ON generation_hourly
FOR EACH ROW
INSERT INTO generation_dirty (plant_id, month_at)
VALUES (OLD.plant_id, DATE_FORMAT(OLD.hour_at, '%Y-%m-01'))
ON DUPLICATE KEY UPDATE queued_at=queued_at;

CREATE TRIGGER generation_update_dirty AFTER UPDATE ON generation_hourly
FOR EACH ROW
INSERT INTO generation_dirty (plant_id, month_at)
VALUES (OLD.plant_id, DATE_FORMAT(OLD.hour_at, '%Y-%m-01')),
       (NEW.plant_id, DATE_FORMAT(NEW.hour_at, '%Y-%m-01'))
ON DUPLICATE KEY UPDATE queued_at=queued_at;

-- Serve raw reads during the initial backfill. Install triggers before enqueueing.
INSERT INTO generation_dirty (plant_id, month_at)
SELECT DISTINCT plant_id, DATE_FORMAT(hour_at, '%Y-%m-01')
FROM generation_hourly
ON DUPLICATE KEY UPDATE queued_at=queued_at;

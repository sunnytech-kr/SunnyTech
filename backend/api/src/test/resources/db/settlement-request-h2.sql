CREATE TABLE operation_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    member_id BIGINT NOT NULL REFERENCES member(id),
    settlement_id BIGINT NOT NULL REFERENCES settlement(id),
    job_execution_id BIGINT UNIQUE,
    operation_type VARCHAR(48) NOT NULL,
    active_range_key VARCHAR(255) UNIQUE,
    status VARCHAR(32) NOT NULL,
    failure_code VARCHAR(64),
    requested_at DATETIME(6) NOT NULL,
    started_at DATETIME(6),
    completed_at DATETIME(6)
);

CREATE TABLE generation_hourly (
    plant_id BIGINT NOT NULL REFERENCES plant(id),
    hour_at DATETIME NOT NULL,
    generation_kwh DECIMAL(24,9),
    data_status VARCHAR(32) NOT NULL,
    PRIMARY KEY (plant_id, hour_at)
);

CREATE TABLE smp_hourly (
    market_region VARCHAR(32) NOT NULL,
    hour_at DATETIME NOT NULL,
    price_krw_per_kwh DECIMAL(24,9),
    data_status VARCHAR(32) NOT NULL,
    PRIMARY KEY (market_region, hour_at)
);

CREATE TABLE rec_daily (
    market_region VARCHAR(32) NOT NULL,
    trade_date DATE NOT NULL,
    average_price_krw DECIMAL(24,9),
    trade_volume BIGINT,
    data_status VARCHAR(32) NOT NULL,
    PRIMARY KEY (market_region, trade_date)
);

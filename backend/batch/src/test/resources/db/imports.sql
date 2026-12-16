CREATE TABLE plant (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    source_code VARCHAR(32) NOT NULL,
    external_id VARCHAR(128) NOT NULL,
    name VARCHAR(255) NOT NULL,
    description TEXT,
    region VARCHAR(80),
    market_region VARCHAR(32),
    capacity_kw DECIMAL(20,6),
    rec_weight DECIMAL(12,6),
    monthly_cost_krw BIGINT CHECK (monthly_cost_krw >= 0),
    operation_start_date DATE,
    operation_end_date DATE,
    target_initial_price_krw BIGINT CHECK (target_initial_price_krw > 0),
    discount_rate_pct DECIMAL(12,6),
    total_issued_units BIGINT CHECK (total_issued_units > 0),
    current_version VARCHAR(64),
    last_trade_seq BIGINT NOT NULL DEFAULT 0,
    operation_status VARCHAR(32) NOT NULL DEFAULT 'REGISTERED',
    issued_at DATETIME(6),
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    UNIQUE (source_code, external_id)
);

CREATE TABLE operation_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    member_id BIGINT,
    settlement_id BIGINT,
    job_execution_id BIGINT UNIQUE,
    operation_type VARCHAR(48) NOT NULL,
    data_source VARCHAR(32),
    mode VARCHAR(32),
    from_date DATE,
    to_date DATE,
    active_range_key VARCHAR(255) UNIQUE,
    source_manifest_json JSON,
    request_json JSON,
    result_json JSON,
    status VARCHAR(32) NOT NULL,
    failure_code VARCHAR(64),
    error_message TEXT,
    requested_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    started_at DATETIME(6),
    completed_at DATETIME(6)
);

CREATE TABLE generation_hourly (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    plant_id BIGINT NOT NULL,
    import_log_id BIGINT NOT NULL,
    hour_at DATETIME NOT NULL,
    generation_kwh DECIMAL(24,9) CHECK (generation_kwh >= 0),
    source_code VARCHAR(32) NOT NULL,
    data_status VARCHAR(32) NOT NULL,
    published_at DATETIME(6),
    received_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    UNIQUE (plant_id, hour_at),
    FOREIGN KEY (plant_id) REFERENCES plant(id),
    FOREIGN KEY (import_log_id) REFERENCES operation_log(id)
);

CREATE TABLE smp_hourly (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    import_log_id BIGINT NOT NULL,
    market_region VARCHAR(32) NOT NULL,
    hour_at DATETIME NOT NULL,
    price_krw_per_kwh DECIMAL(24,9),
    source_code VARCHAR(32) NOT NULL,
    data_status VARCHAR(32) NOT NULL,
    published_at DATETIME(6),
    received_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    UNIQUE (market_region, hour_at),
    FOREIGN KEY (import_log_id) REFERENCES operation_log(id)
);

CREATE TABLE rec_daily (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    import_log_id BIGINT NOT NULL,
    market_region VARCHAR(32) NOT NULL,
    trade_date DATE NOT NULL,
    average_price_krw DECIMAL(24,9),
    trade_volume BIGINT,
    source_code VARCHAR(32) NOT NULL,
    data_status VARCHAR(32) NOT NULL,
    published_at DATETIME(6),
    received_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    UNIQUE (market_region, trade_date),
    FOREIGN KEY (import_log_id) REFERENCES operation_log(id)
);

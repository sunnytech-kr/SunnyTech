-- H2 fixture for the KOEN writer. Production DDL lives under infra/mysql/init.
CREATE TABLE IF NOT EXISTS plant (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    source_code VARCHAR(32) NOT NULL,
    external_id VARCHAR(128) NOT NULL,
    name VARCHAR(255) NOT NULL,
    UNIQUE (source_code, external_id)
);

CREATE TABLE IF NOT EXISTS operation_log (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    operation_type VARCHAR(40) NOT NULL,
    data_source VARCHAR(32) NOT NULL,
    mode VARCHAR(16) NOT NULL,
    from_date DATE NOT NULL,
    to_date DATE NOT NULL,
    status VARCHAR(32) NOT NULL,
    result_json JSON,
    requested_at DATETIME(6) NOT NULL,
    started_at DATETIME(6) NOT NULL,
    completed_at DATETIME(6)
);

CREATE TABLE generation_hourly (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    plant_id BIGINT NOT NULL REFERENCES plant(id),
    import_log_id BIGINT NOT NULL REFERENCES operation_log(id),
    hour_at DATETIME NOT NULL,
    generation_kwh DECIMAL(24,9),
    source_code VARCHAR(32) NOT NULL,
    data_status VARCHAR(32) NOT NULL,
    published_at DATETIME(6),
    received_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE (plant_id, hour_at)
);

-- Minimal shared H2 schema for plant detail, generation and revenue read API tests.
-- Keep queried column types aligned with V1__initial_schema.sql. Fixtures own their data;
-- production-only columns and constraints remain covered by MySQL migrations.
CREATE TABLE IF NOT EXISTS plant (
    id BIGINT PRIMARY KEY,
    name VARCHAR(255),
    description TEXT,
    region VARCHAR(80),
    market_region VARCHAR(32),
    capacity_kw DECIMAL(20,6),
    operation_start_date DATE,
    operation_end_date DATE,
    rec_weight DECIMAL(12,6),
    monthly_cost_krw BIGINT,
    current_version VARCHAR(64),
    total_issued_units BIGINT,
    operation_status VARCHAR(32),
    issued_at DATETIME(6)
);

CREATE TABLE IF NOT EXISTS plant_price (
    plant_id BIGINT,
    version VARCHAR(64),
    valuation_id BIGINT,
    unit_price_krw BIGINT,
    trading_status VARCHAR(32),
    effective_at DATETIME(6),
    valid_until_at DATETIME(6),
    PRIMARY KEY (plant_id, version)
);

CREATE TABLE IF NOT EXISTS valuation (
    id BIGINT PRIMARY KEY,
    plant_id BIGINT,
    forecast_id BIGINT,
    annual_dividend_per_unit_krw BIGINT,
    valuation_status VARCHAR(32) DEFAULT 'SUCCESS',
    valued_at DATETIME(6) DEFAULT '2025-01-01'
);

CREATE TABLE IF NOT EXISTS forecast (
    id BIGINT PRIMARY KEY,
    plant_id BIGINT,
    data_as_of DATETIME(6)
);

CREATE TABLE IF NOT EXISTS account (
    id BIGINT PRIMARY KEY,
    plant_id BIGINT,
    kind VARCHAR(32)
);

CREATE TABLE IF NOT EXISTS holding (
    account_id BIGINT,
    plant_id BIGINT,
    quantity BIGINT,
    PRIMARY KEY (account_id, plant_id)
);

CREATE TABLE IF NOT EXISTS generation_hourly (
    plant_id BIGINT NOT NULL,
    hour_at DATETIME NOT NULL,
    generation_kwh DECIMAL(24,9),
    data_status VARCHAR(32) NOT NULL,
    PRIMARY KEY (plant_id, hour_at)
);

CREATE TABLE IF NOT EXISTS smp_hourly (
    market_region VARCHAR(32),
    hour_at DATETIME,
    price_krw_per_kwh DECIMAL(24,9),
    data_status VARCHAR(32),
    PRIMARY KEY (market_region, hour_at)
);

CREATE TABLE IF NOT EXISTS rec_daily (
    market_region VARCHAR(32),
    trade_date DATE,
    average_price_krw DECIMAL(24,9),
    trade_volume BIGINT,
    data_status VARCHAR(32),
    PRIMARY KEY (market_region, trade_date)
);

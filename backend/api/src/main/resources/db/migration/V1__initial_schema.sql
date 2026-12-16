-- SunnyTech local baseline. Monetary balances and final payouts use whole KRW.
CREATE TABLE member (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE,
    password_hash VARCHAR(255),
    role VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6)
);

-- Plants can be imported before trading terms are set.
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

CREATE TABLE account (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    member_id BIGINT UNIQUE,
    plant_id BIGINT,
    kind VARCHAR(32) NOT NULL,
    initial_cash_krw BIGINT NOT NULL CHECK (initial_cash_krw >= 0),
    balance_krw BIGINT NOT NULL CHECK (balance_krw >= 0),
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    UNIQUE (plant_id, kind),
    UNIQUE (id, member_id),
    CHECK ((member_id IS NULL) <> (plant_id IS NULL)),
    FOREIGN KEY (member_id) REFERENCES member(id),
    FOREIGN KEY (plant_id) REFERENCES plant(id)
);

CREATE TABLE forecast (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    plant_id BIGINT NOT NULL,
    as_of DATETIME(6) NOT NULL,
    data_as_of DATETIME(6) NOT NULL,
    start_month DATE NOT NULL,
    horizon_months INT NOT NULL CHECK (horizon_months > 0),
    model_version VARCHAR(64) NOT NULL,
    input_hash CHAR(64) NOT NULL UNIQUE,
    inputs_json JSON NOT NULL,
    assumptions_json JSON NOT NULL,
    warnings_json JSON,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (plant_id, id),
    FOREIGN KEY (plant_id) REFERENCES plant(id)
);

CREATE TABLE forecast_month (
    forecast_id BIGINT NOT NULL,
    target_month DATE NOT NULL,
    generation_kwh DECIMAL(24,9) NOT NULL,
    smp_price_krw_per_kwh DECIMAL(24,9) NOT NULL,
    rec_price_krw DECIMAL(24,9) NOT NULL,
    PRIMARY KEY (forecast_id, target_month),
    FOREIGN KEY (forecast_id) REFERENCES forecast(id)
);

CREATE TABLE valuation (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    plant_id BIGINT NOT NULL,
    forecast_id BIGINT,
    estimated_plant_value_krw BIGINT,
    discount_rate_pct DECIMAL(12,6),
    remaining_years_decimal DECIMAL(12,6),
    annual_dividend_per_unit_krw BIGINT,
    assumptions_json JSON,
    risk_level VARCHAR(32),
    risk_json JSON,
    explanation_json JSON,
    valuation_status VARCHAR(32) NOT NULL,
    analysis_status VARCHAR(32) NOT NULL,
    failure_code VARCHAR(64),
    valued_at DATETIME(6),
    generated_at DATETIME(6),
    UNIQUE (plant_id, id),
    FOREIGN KEY (plant_id) REFERENCES plant(id),
    FOREIGN KEY (plant_id, forecast_id) REFERENCES forecast(plant_id, id)
);

CREATE TABLE plant_price (
    plant_id BIGINT NOT NULL,
    version VARCHAR(64) NOT NULL,
    valuation_id BIGINT NOT NULL,
    unit_price_krw BIGINT NOT NULL CHECK (unit_price_krw > 0),
    trading_status VARCHAR(32) NOT NULL,
    change_reason VARCHAR(255) NOT NULL,
    effective_at DATETIME(6) NOT NULL,
    valid_until_at DATETIME(6),
    PRIMARY KEY (plant_id, version),
    FOREIGN KEY (plant_id) REFERENCES plant(id),
    FOREIGN KEY (plant_id, valuation_id) REFERENCES valuation(plant_id, id),
    CHECK (valid_until_at > effective_at)
);

ALTER TABLE plant ADD FOREIGN KEY (id, current_version) REFERENCES plant_price(plant_id, version);

CREATE TABLE holding (
    account_id BIGINT NOT NULL,
    plant_id BIGINT NOT NULL,
    quantity BIGINT NOT NULL CHECK (quantity >= 0),
    acquisition_cost_krw BIGINT NOT NULL CHECK (acquisition_cost_krw >= 0),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (account_id, plant_id),
    FOREIGN KEY (account_id) REFERENCES account(id),
    FOREIGN KEY (plant_id) REFERENCES plant(id)
);

CREATE TABLE trade (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    member_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    plant_id BIGINT NOT NULL,
    price_version VARCHAR(64) NOT NULL,
    trade_seq BIGINT NOT NULL,
    idempotency_key VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    request_hash CHAR(64) NOT NULL,
    side VARCHAR(16) NOT NULL,
    quantity BIGINT NOT NULL CHECK (quantity > 0),
    unit_price_krw BIGINT NOT NULL CHECK (unit_price_krw > 0),
    amount_krw BIGINT NOT NULL CHECK (amount_krw > 0),
    acquisition_cost_krw BIGINT NOT NULL,
    realized_pnl_krw BIGINT NOT NULL,
    remaining_cash_krw BIGINT NOT NULL,
    holding_quantity BIGINT NOT NULL,
    executed_at DATETIME(6) NOT NULL,
    UNIQUE (member_id, idempotency_key),
    UNIQUE (plant_id, trade_seq),
    FOREIGN KEY (member_id) REFERENCES member(id),
    FOREIGN KEY (account_id, member_id) REFERENCES account(id, member_id),
    FOREIGN KEY (plant_id, price_version) REFERENCES plant_price(plant_id, version)
);

CREATE TABLE settlement (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    plant_id BIGINT NOT NULL,
    settlement_month DATE NOT NULL,
    period_start_at DATETIME(6) NOT NULL,
    period_end_at DATETIME(6) NOT NULL,
    settlement_duration_seconds BIGINT NOT NULL CHECK (settlement_duration_seconds >= 0),
    generation_kwh DECIMAL(24,9),
    weighted_smp_price DECIMAL(24,9),
    smp_revenue_krw BIGINT,
    rec_quantity DECIMAL(24,9),
    rec_price_krw DECIMAL(24,9),
    rec_revenue_krw BIGINT,
    total_revenue_krw BIGINT,
    operating_cost_krw BIGINT,
    operating_pnl_krw BIGINT,
    distributable_income_krw BIGINT CHECK (distributable_income_krw >= 0),
    total_issued_units BIGINT,
    platform_unit_seconds BIGINT,
    platform_allocated_pnl_krw DECIMAL(38,12),
    allocation_factor DECIMAL(38,24),
    platform_amount_krw BIGINT,
    rounding_remainder_krw BIGINT,
    cutoff_trade_seq BIGINT,
    data_as_of DATETIME(6),
    inputs_json JSON,
    snapshot_fixed_at DATETIME(6),
    missing_sources_json JSON,
    status VARCHAR(32) NOT NULL,
    completed_at DATETIME(6),
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (plant_id, settlement_month),
    CHECK (DAYOFMONTH(settlement_month) = 1),
    FOREIGN KEY (plant_id) REFERENCES plant(id)
);

CREATE TABLE dividend (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    settlement_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    holding_unit_seconds BIGINT NOT NULL CHECK (holding_unit_seconds >= 0),
    allocated_smp_revenue_krw DECIMAL(38,12) NOT NULL,
    allocated_rec_revenue_krw DECIMAL(38,12) NOT NULL,
    allocated_operating_cost_krw DECIMAL(38,12) NOT NULL,
    allocated_pnl_krw DECIMAL(38,12) NOT NULL,
    scheduled_amount_krw BIGINT NOT NULL CHECK (scheduled_amount_krw >= 0),
    paid_amount_krw BIGINT NOT NULL DEFAULT 0 CHECK (paid_amount_krw >= 0),
    status VARCHAR(32) NOT NULL,
    failure_code VARCHAR(64),
    paid_at DATETIME(6),
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (settlement_id, account_id),
    FOREIGN KEY (settlement_id) REFERENCES settlement(id),
    FOREIGN KEY (account_id) REFERENCES account(id)
);

CREATE TABLE ledger_event (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    kind VARCHAR(32) NOT NULL,
    trade_id BIGINT UNIQUE,
    dividend_id BIGINT UNIQUE,
    settlement_id BIGINT UNIQUE,
    funded_account_id BIGINT UNIQUE,
    issued_plant_id BIGINT UNIQUE,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CHECK ((trade_id IS NOT NULL) + (dividend_id IS NOT NULL) + (settlement_id IS NOT NULL)
           + (funded_account_id IS NOT NULL) + (issued_plant_id IS NOT NULL) = 1),
    FOREIGN KEY (trade_id) REFERENCES trade(id),
    FOREIGN KEY (dividend_id) REFERENCES dividend(id),
    FOREIGN KEY (settlement_id) REFERENCES settlement(id),
    FOREIGN KEY (funded_account_id) REFERENCES account(id),
    FOREIGN KEY (issued_plant_id) REFERENCES plant(id)
);

CREATE TABLE cash_entry (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    delta_krw BIGINT NOT NULL,
    balance_after_krw BIGINT NOT NULL CHECK (balance_after_krw >= 0),
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    FOREIGN KEY (event_id) REFERENCES ledger_event(id),
    FOREIGN KEY (account_id) REFERENCES account(id)
);

CREATE TABLE unit_entry (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    plant_id BIGINT NOT NULL,
    delta_units BIGINT NOT NULL,
    quantity_after BIGINT NOT NULL CHECK (quantity_after >= 0),
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    FOREIGN KEY (event_id) REFERENCES ledger_event(id),
    FOREIGN KEY (account_id, plant_id) REFERENCES holding(account_id, plant_id)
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
    completed_at DATETIME(6),
    FOREIGN KEY (member_id) REFERENCES member(id),
    FOREIGN KEY (settlement_id) REFERENCES settlement(id)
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

CREATE TABLE plant_month (
    plant_id BIGINT NOT NULL,
    target_month DATE NOT NULL,
    generation_kwh DECIMAL(24,9),
    weighted_smp_price DECIMAL(24,9),
    smp_revenue_krw BIGINT,
    rec_quantity DECIMAL(24,9),
    rec_price_krw DECIMAL(24,9),
    rec_revenue_krw BIGINT,
    total_revenue_krw BIGINT,
    operating_cost_krw BIGINT,
    data_status VARCHAR(32) NOT NULL,
    data_as_of DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (plant_id, target_month),
    CHECK (DAYOFMONTH(target_month) = 1),
    FOREIGN KEY (plant_id) REFERENCES plant(id)
);

CREATE ALIAS UTC_TIMESTAMP AS '
  java.time.LocalDateTime now(int digits) {
    return java.time.LocalDateTime.of(2026, 12, 2, 1, 0);
  }
';
CREATE TABLE plant (
  id BIGINT PRIMARY KEY, market_region VARCHAR(32), rec_weight DECIMAL(12,6),
  monthly_cost_krw BIGINT, total_issued_units BIGINT, issued_at DATETIME(6)
);
CREATE TABLE settlement (
  id BIGINT PRIMARY KEY, plant_id BIGINT, settlement_month DATE, period_start_at DATETIME(6),
  period_end_at DATETIME(6), settlement_duration_seconds BIGINT, generation_kwh DECIMAL(24,9),
  weighted_smp_price DECIMAL(24,9), smp_revenue_krw BIGINT, rec_quantity DECIMAL(24,9),
  rec_price_krw DECIMAL(24,9), rec_revenue_krw BIGINT, total_revenue_krw BIGINT,
  operating_cost_krw BIGINT, operating_pnl_krw BIGINT, distributable_income_krw BIGINT,
  paid_total_krw BIGINT NOT NULL DEFAULT 0,
  total_issued_units BIGINT, platform_unit_seconds BIGINT, platform_allocated_pnl_krw DECIMAL(38,12),
  allocation_factor DECIMAL(38,24), platform_amount_krw BIGINT, rounding_remainder_krw BIGINT,
  cutoff_trade_seq BIGINT, data_as_of DATETIME(6), inputs_json JSON, snapshot_fixed_at DATETIME(6),
  missing_sources_json JSON, status VARCHAR(32), completed_at DATETIME(6)
);
CREATE TABLE operation_log (
  id BIGINT PRIMARY KEY, settlement_id BIGINT, operation_type VARCHAR(32), status VARCHAR(32),
  active_range_key VARCHAR(255) UNIQUE, started_at DATETIME(6), completed_at DATETIME(6),
  failure_code VARCHAR(64), job_execution_id BIGINT UNIQUE
);
CREATE TABLE account(id BIGINT PRIMARY KEY, plant_id BIGINT, kind VARCHAR(32),
  balance_krw BIGINT CHECK(balance_krw>=0), updated_at DATETIME(6));
CREATE TABLE trade(id BIGINT PRIMARY KEY,plant_id BIGINT,trade_seq BIGINT,executed_at DATETIME(6),
  account_id BIGINT,side VARCHAR(16),quantity BIGINT);
CREATE TABLE ledger_event(
  id BIGINT AUTO_INCREMENT PRIMARY KEY, kind VARCHAR(32), trade_id BIGINT UNIQUE,
  issued_plant_id BIGINT UNIQUE, settlement_id BIGINT UNIQUE, dividend_id BIGINT UNIQUE,
  created_at DATETIME(6)
);
CREATE TABLE unit_entry(id BIGINT PRIMARY KEY,event_id BIGINT,plant_id BIGINT,
  account_id BIGINT,delta_units BIGINT,UNIQUE(event_id,account_id));
CREATE TABLE cash_entry(id BIGINT AUTO_INCREMENT PRIMARY KEY,event_id BIGINT,account_id BIGINT,
  delta_krw BIGINT CHECK(delta_krw<>0),balance_after_krw BIGINT CHECK(balance_after_krw>=0),
  created_at DATETIME(6), UNIQUE(event_id,account_id));
CREATE TABLE dividend(
  id BIGINT AUTO_INCREMENT PRIMARY KEY,settlement_id BIGINT,account_id BIGINT,holding_unit_seconds BIGINT,
  allocated_smp_revenue_krw DECIMAL(38,12),allocated_rec_revenue_krw DECIMAL(38,12),
  allocated_operating_cost_krw DECIMAL(38,12),allocated_pnl_krw DECIMAL(38,12),
  scheduled_amount_krw BIGINT,paid_amount_krw BIGINT DEFAULT 0,status VARCHAR(32),
  failure_code VARCHAR(64),paid_at DATETIME(6),UNIQUE(settlement_id,account_id)
);
CREATE TABLE generation_hourly(plant_id BIGINT,hour_at DATETIME(6),generation_kwh DECIMAL(24,9),
  import_log_id BIGINT,data_status VARCHAR(32));
CREATE TABLE smp_hourly(market_region VARCHAR(32),hour_at DATETIME(6),price_krw_per_kwh DECIMAL(24,9),
  import_log_id BIGINT,data_status VARCHAR(32));
CREATE TABLE rec_daily(market_region VARCHAR(32),trade_date DATE,average_price_krw DECIMAL(24,9),
  trade_volume BIGINT,import_log_id BIGINT,data_status VARCHAR(32));

INSERT INTO plant VALUES(1,'SEOUL',0,0,3,'2026-11-30 14:00:00');
INSERT INTO settlement(id,plant_id,settlement_month,period_start_at,period_end_at,cutoff_trade_seq,status)
  VALUES(1,1,'2026-11-01','2026-11-30 14:00:00','2026-11-30 15:00:00',2,'PROCESSING');
INSERT INTO operation_log(id,settlement_id,operation_type,status,active_range_key)
  VALUES(1,1,'SETTLEMENT_RUN','QUEUED','SETTLEMENT:1');
INSERT INTO account(id,plant_id,kind,balance_krw) VALUES
  (1,1,'TRADING',0),(2,1,'BUSINESS',0),(3,NULL,'USER',0),(4,NULL,'USER',0);
INSERT INTO trade VALUES(1,1,1,'2026-11-30 14:00:00',3,'BUY',1),
  (2,1,2,'2026-11-30 14:00:00',4,'BUY',1);
INSERT INTO ledger_event(id,kind,issued_plant_id,trade_id) VALUES
  (10,'ISSUE',1,NULL),(11,'BUY',NULL,1),(12,'BUY',NULL,2);
INSERT INTO unit_entry VALUES(1,10,1,1,3),(2,11,1,1,-1),(3,11,1,3,1),(4,12,1,1,-1),(5,12,1,4,1);
INSERT INTO generation_hourly VALUES(1,'2026-11-30 23:00:00',1,100,'COMPLETE');
INSERT INTO smp_hourly VALUES('SEOUL','2026-11-30 23:00:00',300,101,'COMPLETE');
INSERT INTO rec_daily VALUES('SEOUL','2026-11-30',NULL,0,102,'COMPLETE');

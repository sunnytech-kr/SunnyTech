-- Trades happen in January (UTC), before the February settlement cutoff.
UPDATE trade SET executed_at=TIMESTAMPADD(SECOND,id,'2025-01-02 00:00:00');
UPDATE ledger_event e JOIN trade t ON e.trade_id=t.id SET e.created_at=t.executed_at;
UPDATE cash_entry c JOIN ledger_event e ON e.id=c.event_id
SET c.created_at=e.created_at WHERE e.kind='BUY';
UPDATE holding SET updated_at='2025-01-03';

-- Identical daylight profile on all four plants. Inputs use KST.
UPDATE generation_hourly SET generation_kwh=IF(HOUR(hour_at) BETWEEN 8 AND 17,500,0);
INSERT INTO smp_hourly(import_log_id,market_region,hour_at,price_krw_per_kwh,
                       source_code,data_status,received_at)
SELECT 1,'MAINLAND',hour_at,200,'PERF','COMPLETE',received_at
FROM generation_hourly WHERE plant_id=1;
INSERT INTO rec_daily(import_log_id,market_region,trade_date,average_price_krw,trade_volume,
                      source_code,data_status,received_at)
SELECT 1,'NATIONAL',DATE(hour_at),50000,1,'PERF','COMPLETE',received_at
FROM generation_hourly WHERE plant_id=1 AND HOUR(hour_at)=23;
INSERT INTO settlement(id,plant_id,settlement_month,period_start_at,period_end_at,
                       settlement_duration_seconds,cutoff_trade_seq,status)
SELECT id,id,'2025-02-01','2025-01-31 15:00:00','2025-02-28 15:00:00',
       2419200,last_trade_seq,'PROCESSING' FROM plant ORDER BY id;
INSERT INTO operation_log(settlement_id,operation_type,status,active_range_key)
SELECT id,'SETTLEMENT_RUN','QUEUED',CONCAT('SETTLEMENT:',id) FROM settlement ORDER BY id;

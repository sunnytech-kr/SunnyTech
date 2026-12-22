-- Synthetic fixtures only. All IDs and timestamps are explicit for reproducible reloads.
CREATE TEMPORARY TABLE perf_guard (ok INT NOT NULL CHECK (ok = 1));
INSERT INTO perf_guard SELECT DATABASE() = 'sunnytech_perf'
    AND @members > 0 AND @plants > 0 AND @hours > 0
    AND @trades BETWEEN 0 AND @members * 1000
    AND @hours * @plants <= 10000000
    AND GREATEST(@members, @plants, @hours, @trades) <= 10000000
    AND NOT EXISTS (SELECT 1 FROM member)
    AND NOT EXISTS (SELECT 1 FROM plant);

-- Generate zero-based indices in blocks of 1000 without recursive depth overrides.
CREATE TEMPORARY TABLE perf_n (n INT PRIMARY KEY);
SET @size = GREATEST(@members, @plants, @hours, @trades);
INSERT INTO perf_n
WITH RECURSIVE digits(n) AS (
    SELECT 0 UNION ALL SELECT n + 1 FROM digits WHERE n < 999
)
SELECT a.n * 1000000 + b.n * 1000 + c.n
FROM digits a STRAIGHT_JOIN digits b STRAIGHT_JOIN digits c
WHERE a.n * 1000000 < @size AND b.n * 1000 < @size
  AND a.n * 1000000 + b.n * 1000 + c.n < @size;

SET @issued = '2025-01-01 00:00:00';
SET @buyers = LEAST(@members, @trades);
SET @price = 10000;
SET @units = 100000 + ((@trades + @plants - 1) DIV @plants);
SET @reserve = @units * @price DIV 10;
SET @rotation = MOD(MOD(@seed, @plants) + @plants, @plants);
SET @event_base = @members + 2 * @plants;

INSERT INTO member (id,email,password_hash,role,status,created_at,updated_at)
SELECT n+1, CONCAT('perf',n+1,'@example.test'), @password_hash, 'USER','ACTIVE',@issued,@issued
FROM perf_n WHERE n < @members;

INSERT INTO plant (id,source_code,external_id,name,region,market_region,capacity_kw,
    rec_weight,monthly_cost_krw,operation_start_date,operation_end_date,target_initial_price_krw,
    discount_rate_pct,total_issued_units,last_trade_seq,operation_status,issued_at,
    admin_trading_status,admin_status_updated_at,created_at,updated_at)
SELECT n+1,'PERF',CONCAT('perf-',n+1),CONCAT('Perf Solar ',n+1),'Seoul','MAINLAND',1000,
    1,100000,'2025-01-01','2044-12-31',@price,8,@units,
    (@trades DIV @plants) + (MOD(n+@plants-@rotation,@plants) < MOD(@trades,@plants)),
    'ACTIVE',@issued,'ACTIVE',@issued,@issued,@issued
FROM perf_n WHERE n < @plants;

INSERT INTO valuation (id,plant_id,estimated_plant_value_krw,discount_rate_pct,
    remaining_years_decimal,annual_dividend_per_unit_krw,risk_level,
    valuation_status,analysis_status,valued_at)
SELECT id,id,@units*@price,8,20,@price DIV 20,'LOW','SUCCESS','PENDING',@issued FROM plant;
INSERT INTO plant_price (plant_id,version,valuation_id,unit_price_krw,trading_status,
    change_reason,effective_at,valid_until_at)
SELECT id,'v1',id,@price,'ACTIVE','INITIAL_ISSUANCE',@issued,'2045-01-01' FROM plant;
UPDATE plant SET current_version='v1',updated_at=@issued WHERE id > 0;

-- Allocate contiguous ranges of trade indices to buyers. The first trade for
-- buyer k (zero-based) is ceil(k * trade_count / buyer_count).
INSERT INTO account (id,member_id,kind,initial_cash_krw,balance_krw,created_at,updated_at)
SELECT n+1,n+1,'USER',10000000,
    10000000 - @price * IF(n < @buyers,
        (((n+1)*@trades+@buyers-1) DIV @buyers) - ((n*@trades+@buyers-1) DIV @buyers),0),
    @issued,@issued
FROM perf_n WHERE n < @members;
INSERT INTO account (id,plant_id,kind,initial_cash_krw,balance_krw,created_at,updated_at)
SELECT @members+id,id,'TRADING',@reserve,@reserve+last_trade_seq*@price,@issued,@issued FROM plant
UNION ALL
SELECT @members+@plants+id,id,'BUSINESS',0,0,@issued,@issued FROM plant;

INSERT INTO holding (account_id,plant_id,quantity,acquisition_cost_krw,updated_at)
SELECT @members+id,id,@units-last_trade_seq,0,@issued FROM plant;
INSERT INTO ledger_event (id,kind,funded_account_id,created_at)
SELECT id,IF(kind='USER','INITIAL_CREDIT','TRADING_FUNDING'),id,@issued
FROM account WHERE initial_cash_krw > 0;
INSERT INTO ledger_event (id,kind,issued_plant_id,created_at)
SELECT @members+@plants+id,'ISSUE',id,@issued FROM plant;
INSERT INTO cash_entry (id,event_id,account_id,delta_krw,balance_after_krw,created_at)
SELECT id,id,id,initial_cash_krw,initial_cash_krw,@issued FROM account WHERE initial_cash_krw > 0;
INSERT INTO unit_entry (id,event_id,account_id,plant_id,delta_units,quantity_after,created_at)
SELECT id,@members+@plants+id,@members+id,id,@units,@units,@issued FROM plant;

-- Round-robin across plants, with one unit bought per trade. The seed rotates
-- plant assignment without changing each buyer's budget.
INSERT INTO trade (id,member_id,account_id,plant_id,price_version,trade_seq,idempotency_key,
    request_hash,side,quantity,unit_price_krw,amount_krw,acquisition_cost_krw,realized_pnl_krw,
    remaining_cash_krw,holding_quantity,executed_at)
SELECT n+1,buyer+1,buyer+1,pid,'v1',1+(n DIV @plants),CONCAT('perf-',n+1),
    SHA2(CONCAT(pid,CHAR(10),'BUY',CHAR(10),'1',CHAR(10),'v1'),256),
    'BUY',1,@price,@price,@price,0,10000000-(idx+1)*@price,1+(idx DIV @plants),
    TIMESTAMPADD(SECOND,1+((n*31535999) DIV @trades),@issued)
FROM (
    SELECT t.*,n-((buyer*@trades+@buyers-1) DIV @buyers) AS idx
    FROM (
        SELECT n,(n*@buyers) DIV @trades AS buyer,1+MOD(n+@rotation,@plants) AS pid
        FROM perf_n WHERE n < @trades
    ) t
) numbered;

INSERT INTO holding (account_id,plant_id,quantity,acquisition_cost_krw,updated_at)
SELECT account_id,plant_id,COUNT(*),SUM(amount_krw),MAX(executed_at)
FROM trade GROUP BY account_id,plant_id;
INSERT INTO ledger_event (id,kind,trade_id,created_at)
SELECT @event_base+id,'BUY',id,executed_at FROM trade;

INSERT INTO cash_entry (id,event_id,account_id,delta_krw,balance_after_krw,created_at)
SELECT @members+@plants+2*t.id-1+p,@event_base+t.id,
    IF(p,@members+plant_id,account_id),IF(p,@price,-@price),
    IF(p,@reserve+trade_seq*@price,remaining_cash_krw),executed_at
FROM trade t STRAIGHT_JOIN (SELECT 0 p UNION ALL SELECT 1) sides;
INSERT INTO unit_entry (id,event_id,account_id,plant_id,delta_units,quantity_after,created_at)
SELECT @plants+2*t.id-1+p,@event_base+t.id,IF(p,@members+plant_id,account_id),
    plant_id,IF(p,-1,1),IF(p,@units-trade_seq,holding_quantity),executed_at
FROM trade t STRAIGHT_JOIN (SELECT 0 p UNION ALL SELECT 1) sides;

INSERT INTO operation_log (id,operation_type,data_source,status,requested_at,completed_at)
VALUES (1,'PERF_SEED','PERF','SUCCESS',@issued,TIMESTAMPADD(HOUR,@hours,@issued));
-- Synthetic KST hourly intervals. Nighttime zeroes are complete observations.
INSERT INTO generation_hourly (id,plant_id,import_log_id,hour_at,generation_kwh,
    source_code,data_status,published_at,received_at,updated_at)
SELECT (p.id-1)*@hours+n+1,p.id,1,TIMESTAMPADD(HOUR,n,@issued),
    GREATEST(0,6-ABS(MOD(n,24)-12)) * (100+MOD(CRC32(CONCAT_WS('-',@seed,p.id,n)),61)),
    'PERF','COMPLETE',TIMESTAMPADD(HOUR,n+1,@issued),TIMESTAMPADD(HOUR,n+1,@issued),
    TIMESTAMPADD(HOUR,n+1,@issued)
FROM plant p STRAIGHT_JOIN perf_n ON n < @hours;
DROP TEMPORARY TABLE perf_n, perf_guard;

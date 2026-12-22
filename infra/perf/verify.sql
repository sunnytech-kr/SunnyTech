-- Run with mysql --batch --skip-column-names. Exclude wall clock times from
-- the repeatability summary. CRC32 is a data fingerprint, not a proof of equality.
START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY;

SELECT COUNT(*) INTO @member_count FROM member;
SELECT COUNT(*), SUM(last_trade_seq), SUM(total_issued_units)
  INTO @plant_count, @seq_count, @issued FROM plant;

SELECT COUNT(*), COALESCE(SUM(hours_known), 0), COALESCE(SUM(kwh), 0),
       COUNT(IF(hours_known <> @hours OR valid_hours <> @hours
                OR span_seconds <> (@hours - 1) * 3600, 1, NULL))
  INTO @series, @generation_count, @kwh, @bad_series
  FROM (
    SELECT plant_id, COUNT(*) AS hours_known, SUM(generation_kwh) AS kwh,
           COUNT(IF(data_status = 'COMPLETE' AND source_code = 'PERF'
                    AND hour_at = TIMESTAMPADD(HOUR, MOD(id-1,@hours), '2025-01-01 00:00:00')
                    AND generation_kwh = GREATEST(0,6-ABS(MOD(MOD(id-1,@hours),24)-12))
                        * (100+MOD(CRC32(CONCAT_WS('-',@seed,plant_id,MOD(id-1,@hours))),61)),
                    generation_kwh, NULL)) AS valid_hours,
           TIMESTAMPDIFF(SECOND, MIN(hour_at), MAX(hour_at)) AS span_seconds
      FROM generation_hourly GROUP BY plant_id
  ) AS hourly;

-- Include initial funding in the ledger total exactly once. BUSINESS accounts
-- start empty and have no entries in this workload. Scan the clustered index
-- once instead of looking up delta values from non-covering account indexes.
SELECT COUNT(*), COUNT(IF(a.kind = 'USER', 1, NULL)), SUM(a.balance_krw),
       SUM(a.initial_cash_krw), SUM(c.entries),
       SUM(a.balance_krw <> COALESCE(c.net, 0)),
       SUM(CRC32(CONCAT_WS(':', a.id, a.balance_krw)))
  INTO @accounts, @users, @balance, @funding, @cash_rows, @bad_cash, @balance_crc
  FROM account a LEFT JOIN (
    SELECT account_id, SUM(delta_krw) AS net, COUNT(*) AS entries
      FROM cash_entry FORCE INDEX (PRIMARY) GROUP BY account_id
  ) AS c ON c.account_id = a.id;

SELECT COUNT(*), SUM(h.quantity), SUM(u.entries),
       SUM(h.quantity <> COALESCE(u.net, 0)),
       SUM(CRC32(CONCAT_WS(':', h.account_id, h.plant_id, h.quantity)))
  INTO @holdings, @held, @unit_rows, @bad_units, @holding_crc
  FROM holding h LEFT JOIN (
    SELECT account_id, plant_id, SUM(delta_units) AS net, COUNT(*) AS entries
      FROM unit_entry FORCE INDEX (PRIMARY) GROUP BY account_id, plant_id
  ) AS u USING (account_id, plant_id);

-- seed.sql places the two legs of each purchase next to each other in PK
-- order. Check both against the original trade, including its user snapshot.
SELECT COUNT(*), COALESCE(SUM(t.amount_krw), 0),
       COALESCE(SUM(CRC32(CONCAT_WS(':', t.id, t.member_id, t.plant_id, t.amount_krw))), 0),
       COALESCE(SUM(t.side <> 'BUY' OR t.quantity <> 1
           OR t.amount_krw <> t.unit_price_krw OR t.account_id <> t.member_id
           OR t.plant_id <> 1+MOD(t.id-1+@seed,@plants)
           OR t.trade_seq <> 1+((t.id-1) DIV @plants)
           OR credit.balance_after_krw <> (100000+((@trades+@plants-1) DIV @plants))
                * 1000 + t.trade_seq * t.amount_krw
           OR sold.quantity_after <> 100000+((@trades+@plants-1) DIV @plants)-t.trade_seq
           OR e.kind <> 'BUY' OR NOT (e.trade_id <=> t.id)
           OR debit.event_id <> e.id OR credit.event_id <> e.id
           OR debit.account_id <> t.account_id OR credit.account_id <> @members + t.plant_id
           OR debit.delta_krw <> -t.amount_krw OR credit.delta_krw <> t.amount_krw
           OR debit.balance_after_krw <> t.remaining_cash_krw
           OR acquired.event_id <> e.id OR sold.event_id <> e.id
           OR acquired.account_id <> t.account_id OR sold.account_id <> credit.account_id
           OR acquired.plant_id <> t.plant_id OR sold.plant_id <> t.plant_id
           OR acquired.delta_units <> t.quantity OR sold.delta_units <> -t.quantity
           OR acquired.quantity_after <> t.holding_quantity), 0)
  INTO @paired, @volume, @trade_crc, @bad_trades
  FROM trade t FORCE INDEX (PRIMARY)
  STRAIGHT_JOIN ledger_event e ON e.id = @members + 2 * @plants + t.id
  STRAIGHT_JOIN cash_entry debit ON debit.id = @members + @plants + 2 * t.id - 1
  STRAIGHT_JOIN cash_entry credit ON credit.id = debit.id + 1
  STRAIGHT_JOIN unit_entry acquired ON acquired.id = @plants + 2 * t.id - 1
  STRAIGHT_JOIN unit_entry sold ON sold.id = acquired.id + 1;

SELECT COUNT(*) INTO @actual_trades FROM trade;
SELECT COUNT(*) INTO @events FROM ledger_event;
COMMIT;

SELECT 'seed/members/plants/hours/kWh/bad_series', @seed, @member_count, @plant_count,
       @generation_count, @kwh, @bad_series;
SELECT 'trades/paired/events/KRW/bad_trades/checksum', @actual_trades, @paired, @events,
       @volume, @bad_trades, @trade_crc;
SELECT 'accounts/cash_entries/KRW/bad_cash/checksum', @accounts, @cash_rows, @balance,
       @bad_cash, @balance_crc;
SELECT 'holdings/unit_entries/units/bad_units/checksum', @holdings, @unit_rows, @held,
       @bad_units, @holding_crc;
SELECT IF(@member_count = @members AND @plant_count = @plants
          AND @series = @plants AND @bad_series = 0
          AND @actual_trades = @trades AND @paired = @trades AND @bad_trades = 0
          AND @seq_count = @trades AND @events = @members + 2 * @plants + @trades
          AND @accounts = @members + 2 * @plants AND @users = @members
          AND @cash_rows = @members + @plants + 2 * @trades
          AND @bad_cash = 0 AND @balance = @funding
          AND @unit_rows = @plants + 2 * @trades
          AND @bad_units = 0 AND @held = @issued, 'OK', 'FAIL');

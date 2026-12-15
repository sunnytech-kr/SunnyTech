INSERT INTO `member` (id, email, password_hash, role, status, created_at, updated_at) VALUES
  (1, '1@example.com', 'unused', 'USER', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
  (2, '2@example.com', 'unused', 'USER', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP);

INSERT INTO account (id, member_id, plant_id, kind, initial_cash_krw, balance_krw, created_at, updated_at) VALUES
  (11, 1, NULL, 'USER', 10000000, 9991700, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
  (22, 2, NULL, 'USER', 10000000, 10000000, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
  (33, NULL, 1, 'TRADING', 100000, 109500, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
  (44, NULL, 1, 'BUSINESS', 0, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP);

INSERT INTO ledger_event (id, kind, trade_id, dividend_id, funded_account_id, created_at) VALUES
  (101, 'INITIAL_CREDIT', NULL, NULL, 11, CURRENT_TIMESTAMP),
  (102, 'BUY', 41, NULL, NULL, CURRENT_TIMESTAMP),
  (103, 'REDEEM', 42, NULL, NULL, CURRENT_TIMESTAMP),
  (104, 'DIVIDEND', NULL, 51, NULL, CURRENT_TIMESTAMP),
  (105, 'INITIAL_CREDIT', NULL, NULL, 22, CURRENT_TIMESTAMP);

-- Buy and redemption share the KST day boundary. The dividend starts the next day.
INSERT INTO cash_entry (id, event_id, account_id, delta_krw, balance_after_krw, created_at) VALUES
  (1, 101, 11, 10000000, 10000000, '2026-11-30 14:59:59'),
  (2, 102, 11, -20000, 9980000, '2026-11-30 15:00:00'),
  (3, 103, 11, 10500, 9990500, '2026-11-30 15:00:00'),
  (4, 104, 11, 1200, 9991700, '2026-12-01 15:00:00'),
  (5, 102, 33, 20000, 120000, '2026-11-30 15:00:00'),
  (6, 103, 33, -10500, 109500, '2026-11-30 15:00:00'),
  (7, 104, 44, -1200, 0, '2026-12-01 15:00:00'),
  (8, 105, 22, 10000000, 10000000, '2026-12-02 00:00:00');

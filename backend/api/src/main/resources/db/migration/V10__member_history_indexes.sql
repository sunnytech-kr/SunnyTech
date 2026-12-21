-- Both history queries scan backwards. The id breaks ties at the same timestamp.
CREATE INDEX ix_trade_member_executed_id
    ON trade (member_id, executed_at, id);

CREATE INDEX ix_cash_entry_account_created_id
    ON cash_entry (account_id, created_at, id);

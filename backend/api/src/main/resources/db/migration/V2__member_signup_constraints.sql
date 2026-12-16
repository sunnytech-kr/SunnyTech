ALTER TABLE member
    MODIFY COLUMN email VARCHAR(255) NOT NULL,
    RENAME INDEX email TO uk_member_email;

-- V1은 이벤트당 참조가 하나임을 보장한다. 유형에 맞는 참조인지도 검증한다.
ALTER TABLE ledger_event
    ADD CONSTRAINT ck_ledger_event_reference_kind CHECK (
        (kind IN ('INITIAL_CREDIT', 'TRADING_FUNDING') AND funded_account_id IS NOT NULL)
        OR (kind = 'ISSUE' AND issued_plant_id IS NOT NULL)
        OR (kind IN ('BUY', 'REDEEM') AND trade_id IS NOT NULL)
        OR (kind = 'GENERATION_REVENUE' AND settlement_id IS NOT NULL)
        OR (kind = 'DIVIDEND' AND dividend_id IS NOT NULL)
    );

ALTER TABLE cash_entry
    ADD CONSTRAINT uk_cash_entry_event_account UNIQUE (event_id, account_id),
    ADD CONSTRAINT ck_cash_entry_delta CHECK (delta_krw <> 0);

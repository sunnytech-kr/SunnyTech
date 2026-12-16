-- 회원가입 테스트에서만 사용하는 H2 스키마. MySQL은 Flyway의 V1과 V2를 적용한다.
CREATE TABLE `member` (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255),
    `role` VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT uk_member_email UNIQUE (email)
) ENGINE=InnoDB;

CREATE TABLE account (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    member_id BIGINT,
    plant_id BIGINT,
    kind VARCHAR(32) NOT NULL,
    initial_cash_krw BIGINT NOT NULL,
    balance_krw BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT uk_account_member UNIQUE (member_id),
    CONSTRAINT uk_account_plant_kind UNIQUE (plant_id, kind),
    CONSTRAINT uk_account_id_member UNIQUE (id, member_id),
    CONSTRAINT fk_account_member FOREIGN KEY (member_id) REFERENCES `member` (id),
    CONSTRAINT ck_account_owner CHECK ((member_id IS NULL) <> (plant_id IS NULL)),
    CONSTRAINT ck_account_initial_cash CHECK (initial_cash_krw >= 0),
    CONSTRAINT ck_account_balance CHECK (balance_krw >= 0)
) ENGINE=InnoDB;

CREATE TABLE ledger_event (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    kind VARCHAR(32) NOT NULL,
    trade_id BIGINT,
    dividend_id BIGINT,
    settlement_id BIGINT,
    funded_account_id BIGINT,
    issued_plant_id BIGINT,
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT uk_ledger_event_trade UNIQUE (trade_id),
    CONSTRAINT uk_ledger_event_dividend UNIQUE (dividend_id),
    CONSTRAINT uk_ledger_event_settlement UNIQUE (settlement_id),
    CONSTRAINT uk_ledger_event_funded_account UNIQUE (funded_account_id),
    CONSTRAINT uk_ledger_event_issued_plant UNIQUE (issued_plant_id),
    CONSTRAINT fk_ledger_event_funded_account FOREIGN KEY (funded_account_id) REFERENCES account (id),
    CONSTRAINT ck_ledger_event_reference_count CHECK (
        ((CASE WHEN trade_id IS NULL THEN 0 ELSE 1 END)
         + (CASE WHEN dividend_id IS NULL THEN 0 ELSE 1 END)
         + (CASE WHEN settlement_id IS NULL THEN 0 ELSE 1 END)
         + (CASE WHEN funded_account_id IS NULL THEN 0 ELSE 1 END)
         + (CASE WHEN issued_plant_id IS NULL THEN 0 ELSE 1 END)) = 1
    ),
    CONSTRAINT ck_ledger_event_reference_kind CHECK (
        (kind IN ('INITIAL_CREDIT', 'TRADING_FUNDING') AND funded_account_id IS NOT NULL)
        OR (kind = 'ISSUE' AND issued_plant_id IS NOT NULL)
        OR (kind IN ('BUY', 'REDEEM') AND trade_id IS NOT NULL)
        OR (kind = 'GENERATION_REVENUE' AND settlement_id IS NOT NULL)
        OR (kind = 'DIVIDEND' AND dividend_id IS NOT NULL)
    )
) ENGINE=InnoDB;
CREATE TABLE cash_entry (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    event_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    delta_krw BIGINT NOT NULL,
    balance_after_krw BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT uk_cash_entry_event_account UNIQUE (event_id, account_id),
    CONSTRAINT fk_cash_entry_event FOREIGN KEY (event_id) REFERENCES ledger_event (id),
    CONSTRAINT fk_cash_entry_account FOREIGN KEY (account_id) REFERENCES account (id),
    CONSTRAINT ck_cash_entry_delta CHECK (delta_krw <> 0),
    CONSTRAINT ck_cash_entry_balance CHECK (balance_after_krw >= 0)
) ENGINE=InnoDB;

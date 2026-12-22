-- Pause payment workers until both the backfill and worker upgrade are complete.
ALTER TABLE settlement
    ADD COLUMN paid_total_krw BIGINT NOT NULL DEFAULT 0 CHECK (paid_total_krw >= 0);

UPDATE settlement s
SET paid_total_krw = (
    SELECT COALESCE(SUM(d.paid_amount_krw), 0)
    FROM dividend d
    WHERE d.settlement_id = s.id AND d.status = 'PAID'
);

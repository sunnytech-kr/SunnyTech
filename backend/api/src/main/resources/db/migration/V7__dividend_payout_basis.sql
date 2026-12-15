-- Historical snapshots have no recoverable exact basis. Leave all five columns NULL.
ALTER TABLE dividend ADD COLUMN raw_pnl_numerator VARCHAR(512);
ALTER TABLE dividend ADD COLUMN raw_pnl_denominator VARCHAR(512);
ALTER TABLE dividend ADD COLUMN payout_numerator VARCHAR(512);
ALTER TABLE dividend ADD COLUMN payout_denominator VARCHAR(512);
ALTER TABLE dividend ADD COLUMN accounting_adjustment_krw DECIMAL(38,12);
ALTER TABLE dividend ADD CONSTRAINT ck_dividend_complete_basis CHECK (
  (raw_pnl_numerator IS NULL AND raw_pnl_denominator IS NULL AND payout_numerator IS NULL AND payout_denominator IS NULL AND accounting_adjustment_krw IS NULL)
  OR (raw_pnl_numerator IS NOT NULL AND raw_pnl_denominator IS NOT NULL AND payout_numerator IS NOT NULL AND payout_denominator IS NOT NULL AND accounting_adjustment_krw IS NOT NULL)
);

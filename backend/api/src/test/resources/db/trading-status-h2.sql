CREATE TABLE plant (
 id BIGINT PRIMARY KEY, current_version VARCHAR(64), operation_start_date DATE,
 operation_end_date DATE, issued_at TIMESTAMP(6), updated_at TIMESTAMP(6) NOT NULL
);
CREATE TABLE plant_price (
 plant_id BIGINT NOT NULL, version VARCHAR(64) NOT NULL, valuation_id BIGINT NOT NULL,
 unit_price_krw BIGINT NOT NULL CHECK (unit_price_krw > 0), trading_status VARCHAR(32) NOT NULL,
 change_reason VARCHAR(255) NOT NULL, effective_at TIMESTAMP(6) NOT NULL,
 valid_until_at TIMESTAMP(6), PRIMARY KEY (plant_id, version),
 FOREIGN KEY (plant_id) REFERENCES plant(id), CHECK (valid_until_at > effective_at)
);
ALTER TABLE plant ADD FOREIGN KEY (id, current_version) REFERENCES plant_price(plant_id, version);

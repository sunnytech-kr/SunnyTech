-- Administrator intent survives expiry and price refreshes.
ALTER TABLE plant ADD COLUMN admin_trading_status VARCHAR(32) NULL;
ALTER TABLE plant ADD COLUMN admin_status_updated_at DATETIME(6) NULL;

-- Preserve existing issued products, including legacy lifecycle states.
UPDATE plant
SET admin_trading_status = (
        SELECT pp.trading_status FROM plant_price pp
        WHERE pp.plant_id = plant.id AND pp.version = plant.current_version
    ),
    admin_status_updated_at = updated_at,
    updated_at = updated_at
WHERE issued_at IS NOT NULL AND current_version IS NOT NULL;

CREATE TABLE plant_trading_status_history (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    plant_id BIGINT NOT NULL,
    previous_status VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    reason VARCHAR(255) NOT NULL,
    price_version VARCHAR(64) NOT NULL,
    changed_at DATETIME(6) NOT NULL,
    FOREIGN KEY (plant_id) REFERENCES plant(id),
    FOREIGN KEY (plant_id, price_version) REFERENCES plant_price(plant_id, version)
);

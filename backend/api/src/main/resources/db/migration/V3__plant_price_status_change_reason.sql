-- Keep the machine-readable transition separately from the administrator's explanation.
ALTER TABLE plant_price ADD COLUMN status_change_reason VARCHAR(255) NULL;

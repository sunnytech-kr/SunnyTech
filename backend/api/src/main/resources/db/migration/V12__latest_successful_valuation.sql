-- List and detail both read the latest successful dividend, breaking ties by id.
CREATE INDEX idx_valuation_latest_success
    ON valuation (plant_id, valuation_status, valued_at DESC, id DESC);

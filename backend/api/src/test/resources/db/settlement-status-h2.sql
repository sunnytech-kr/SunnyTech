CREATE TABLE operation_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    settlement_id BIGINT,
    operation_type VARCHAR(48) NOT NULL,
    status VARCHAR(32) NOT NULL,
    failure_code VARCHAR(64),
    started_at DATETIME(6),
    completed_at DATETIME(6),
    FOREIGN KEY (settlement_id) REFERENCES settlement(id)
);

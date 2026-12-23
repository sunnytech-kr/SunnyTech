-- An opaque, stable user handle shared across a member's discoverable credentials.
CREATE TABLE passkey_user (
    member_id BIGINT PRIMARY KEY,
    user_handle VARBINARY(32) NOT NULL UNIQUE,
    FOREIGN KEY (member_id) REFERENCES `member`(id)
);

CREATE TABLE member_passkey (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    member_id BIGINT NOT NULL,
    credential_id VARBINARY(1023) NOT NULL UNIQUE,
    public_key BLOB NOT NULL,
    sign_count BIGINT NOT NULL,
    backup_eligible BOOLEAN NOT NULL,
    backed_up BOOLEAN NOT NULL,
    device_name VARCHAR(50) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    last_used_at TIMESTAMP(6),
    revoked_at TIMESTAMP(6),
    INDEX idx_member_passkey_active (member_id, revoked_at, id),
    FOREIGN KEY (member_id) REFERENCES passkey_user(member_id)
);

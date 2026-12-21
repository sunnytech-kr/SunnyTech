CREATE TABLE plant_photo (
    plant_id BIGINT PRIMARY KEY,
    jpeg MEDIUMBLOB NOT NULL,
    FOREIGN KEY (plant_id) REFERENCES plant(id) ON DELETE CASCADE
);

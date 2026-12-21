CREATE TABLE plant_photo (
    plant_id BIGINT PRIMARY KEY,
    photo_url VARCHAR(2048) NOT NULL,
    FOREIGN KEY (plant_id) REFERENCES plant(id) ON DELETE CASCADE
);

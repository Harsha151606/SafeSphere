ALTER TABLE safety_timers ADD COLUMN grace_seconds INT NOT NULL DEFAULT 0 CHECK (grace_seconds BETWEEN 0 AND 900);
ALTER TABLE emergency_locations ADD COLUMN accuracy_m DOUBLE CHECK (accuracy_m >= 0);
CREATE TABLE location_history (
 alert_id VARCHAR(36) NOT NULL, captured_at BIGINT NOT NULL,
 latitude DOUBLE NOT NULL CHECK(latitude BETWEEN -90 AND 90),
 longitude DOUBLE NOT NULL CHECK(longitude BETWEEN -180 AND 180),
 accuracy_m DOUBLE CHECK(accuracy_m >= 0),
 PRIMARY KEY(alert_id, captured_at), FOREIGN KEY(alert_id) REFERENCES emergency_alerts(id)
);

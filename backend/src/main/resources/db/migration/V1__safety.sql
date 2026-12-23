-- Epoch milliseconds in UTC. The client-generated UUID is shared by a timer and its SOS.
CREATE TABLE users (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 email VARCHAR(160) NOT NULL UNIQUE, name VARCHAR(70) NOT NULL,
 password_hash VARCHAR(100) NOT NULL, recovery_hash VARCHAR(64) NOT NULL,
 pair_hash VARCHAR(64) UNIQUE, pair_until BIGINT, created_at BIGINT NOT NULL
);
CREATE TABLE sessions (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, owner_id BIGINT NOT NULL,
 access_hash VARCHAR(64) NOT NULL UNIQUE, refresh_hash VARCHAR(64) NOT NULL UNIQUE,
 access_until BIGINT NOT NULL, refresh_until BIGINT NOT NULL,
 FOREIGN KEY(owner_id) REFERENCES users(id) ON DELETE CASCADE
);
CREATE TABLE user_devices (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, session_id BIGINT NOT NULL UNIQUE,
 token_hash VARCHAR(64) NOT NULL UNIQUE, token VARCHAR(2048) NOT NULL, updated_at BIGINT NOT NULL,
 FOREIGN KEY(session_id) REFERENCES sessions(id) ON DELETE CASCADE
);
CREATE TABLE trusted_contacts (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, owner_id BIGINT NOT NULL,
 name VARCHAR(70) NOT NULL, phone VARCHAR(16) NOT NULL, priority INT NOT NULL CHECK(priority BETWEEN 1 AND 99),
 recipient_id BIGINT, updated_at BIGINT NOT NULL, removed_at BIGINT,
 FOREIGN KEY(owner_id) REFERENCES users(id), FOREIGN KEY(recipient_id) REFERENCES users(id)
);
CREATE INDEX priority_order ON trusted_contacts(owner_id,removed_at,priority,id);
CREATE TABLE escalation_rules (
 owner_id BIGINT PRIMARY KEY, interval_seconds INT NOT NULL CHECK(interval_seconds BETWEEN 30 AND 3600),
 updated_at BIGINT NOT NULL, FOREIGN KEY(owner_id) REFERENCES users(id)
);
CREATE TABLE safety_timers (
 id VARCHAR(36) PRIMARY KEY, owner_id BIGINT NOT NULL, due_at BIGINT NOT NULL,
 state VARCHAR(16) NOT NULL CHECK(state IN ('ARMED','SAFE','CANCELLED','EXPIRED')),
 updated_at BIGINT NOT NULL, FOREIGN KEY(owner_id) REFERENCES users(id)
);
CREATE INDEX timer_due ON safety_timers(state,due_at);
CREATE TABLE emergency_alerts (
 id VARCHAR(36) PRIMARY KEY, owner_id BIGINT NOT NULL, kind VARCHAR(10) NOT NULL CHECK(kind IN ('SOS','TIMER')),
 state VARCHAR(20) NOT NULL CHECK(state IN ('SUBMITTED','ACKNOWLEDGED','RESOLVED')),
 occurred_at BIGINT NOT NULL, created_at BIGINT NOT NULL, interval_seconds INT NOT NULL, next_at BIGINT,
 FOREIGN KEY(owner_id) REFERENCES users(id)
);
CREATE INDEX owner_history ON emergency_alerts(owner_id,created_at);
CREATE INDEX escalation_due ON emergency_alerts(state,next_at);
CREATE TABLE emergency_locations (
 alert_id VARCHAR(36) PRIMARY KEY, latitude DOUBLE NOT NULL CHECK(latitude BETWEEN -90 AND 90),
 longitude DOUBLE NOT NULL CHECK(longitude BETWEEN -180 AND 180), captured_at BIGINT NOT NULL,
 FOREIGN KEY(alert_id) REFERENCES emergency_alerts(id)
);
CREATE TABLE escalation_events (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, alert_id VARCHAR(36) NOT NULL, contact_id BIGINT NOT NULL,
 recipient_id BIGINT, started_at BIGINT NOT NULL, UNIQUE(alert_id,contact_id),
 FOREIGN KEY(alert_id) REFERENCES emergency_alerts(id), FOREIGN KEY(contact_id) REFERENCES trusted_contacts(id),
 FOREIGN KEY(recipient_id) REFERENCES users(id)
);
CREATE INDEX inbox ON escalation_events(recipient_id,started_at);
CREATE TABLE notification_attempts (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, event_id BIGINT NOT NULL,
 channel VARCHAR(10) NOT NULL CHECK(channel IN ('SMS','FCM','INBOX')),
 status VARCHAR(40) NOT NULL, device_id BIGINT, tries INT NOT NULL DEFAULT 0, retry_at BIGINT,
 code_hash VARCHAR(64) UNIQUE, created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL,
 FOREIGN KEY(event_id) REFERENCES escalation_events(id), FOREIGN KEY(device_id) REFERENCES user_devices(id) ON DELETE SET NULL
);
CREATE INDEX outbox ON notification_attempts(status,retry_at);
CREATE TABLE alert_acknowledgements (
 alert_id VARCHAR(36) PRIMARY KEY, event_id BIGINT NOT NULL, source VARCHAR(12) NOT NULL, acknowledged_at BIGINT NOT NULL,
 FOREIGN KEY(alert_id) REFERENCES emergency_alerts(id), FOREIGN KEY(event_id) REFERENCES escalation_events(id)
);
CREATE TABLE emergency_history (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, alert_id VARCHAR(36) NOT NULL,
 entry VARCHAR(150) NOT NULL, created_at BIGINT NOT NULL,
 FOREIGN KEY(alert_id) REFERENCES emergency_alerts(id)
);
CREATE INDEX history_lookup ON emergency_history(alert_id,id);

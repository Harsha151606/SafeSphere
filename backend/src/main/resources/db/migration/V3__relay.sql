CREATE TABLE relay_devices (
 id VARCHAR(36) PRIMARY KEY, session_id BIGINT NOT NULL UNIQUE, expires BIGINT NOT NULL,
 FOREIGN KEY(session_id) REFERENCES sessions(id) ON DELETE CASCADE
);
CREATE TABLE relay_messages (
 id VARCHAR(36) PRIMARY KEY, owner_id BIGINT NOT NULL, gateway_id BIGINT NOT NULL,
 hops INT NOT NULL CHECK(hops=1), expires BIGINT NOT NULL, accepted_at BIGINT NOT NULL, ack_at BIGINT,
 FOREIGN KEY(id) REFERENCES emergency_alerts(id), FOREIGN KEY(owner_id) REFERENCES users(id),
 FOREIGN KEY(gateway_id) REFERENCES users(id)
);
CREATE INDEX relay_owner ON relay_messages(owner_id,accepted_at);
CREATE INDEX relay_gateway ON relay_messages(gateway_id,accepted_at);

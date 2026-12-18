CREATE TABLE mock_endpoint (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 name VARCHAR(120) NOT NULL,
 method VARCHAR(12) NOT NULL,
 path VARCHAR(500) NOT NULL,
 path_shape VARCHAR(64) NOT NULL,
 enabled BOOLEAN NOT NULL,
 version BIGINT NOT NULL DEFAULT 0,
 UNIQUE(method,path_shape)
);
CREATE TABLE mock_rule (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 endpoint_id BIGINT NOT NULL,
 name VARCHAR(120) NOT NULL,
 priority INT NOT NULL,
 enabled BOOLEAN NOT NULL,
 is_default BOOLEAN NOT NULL,
 document LONGTEXT NOT NULL,
 version BIGINT NOT NULL DEFAULT 0,
 CONSTRAINT fk_mock_rule_endpoint FOREIGN KEY(endpoint_id) REFERENCES mock_endpoint(id) ON DELETE CASCADE
);
CREATE INDEX ix_mock_rule_endpoint ON mock_rule(endpoint_id,priority,id);
CREATE TABLE mock_request_log (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 endpoint_id BIGINT,
 rule_id BIGINT,
 trace_id VARCHAR(36) NOT NULL,
 method VARCHAR(12),
 path VARCHAR(1000),
 status INT NOT NULL,
 duration_ms BIGINT NOT NULL,
 document LONGTEXT NOT NULL,
 created_at DATETIME(6) NOT NULL
);
CREATE INDEX ix_mock_log_endpoint_time ON mock_request_log(endpoint_id,created_at,id);
CREATE INDEX ix_mock_log_trace ON mock_request_log(trace_id);
CREATE INDEX ix_mock_log_time ON mock_request_log(created_at,id);

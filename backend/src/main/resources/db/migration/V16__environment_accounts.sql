CREATE TABLE environment_account (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 environment_id BIGINT NOT NULL,
 name VARCHAR(120) NOT NULL,
 config_cipher LONGTEXT NOT NULL,
 cache_key VARCHAR(64) NOT NULL,
 deleted BOOLEAN NOT NULL DEFAULT FALSE,
 version BIGINT NOT NULL DEFAULT 0,
 UNIQUE(environment_id,name)
);
CREATE TABLE account_token_cache (
 cache_key VARCHAR(64) PRIMARY KEY,
 headers_cipher LONGTEXT,
 refreshed_at DATETIME(6),
 expired_at DATETIME(6),
 next_attempt_at DATETIME(6),
 last_error VARCHAR(255)
);

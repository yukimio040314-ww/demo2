USE mall;

SET @request_no_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'trade_order' AND COLUMN_NAME = 'request_no'
);
SET @request_no_sql = IF(@request_no_exists = 0,
    'ALTER TABLE trade_order ADD COLUMN request_no VARCHAR(64) NOT NULL DEFAULT '''' AFTER order_no',
    'SELECT 1');
PREPARE request_no_statement FROM @request_no_sql;
EXECUTE request_no_statement;
DEALLOCATE PREPARE request_no_statement;

UPDATE trade_order SET request_no = CONCAT('LEGACY-', id) WHERE request_no = '';

SET @request_key_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'trade_order' AND INDEX_NAME = 'uk_order_request'
);
SET @request_key_sql = IF(@request_key_exists = 0,
    'ALTER TABLE trade_order ADD UNIQUE KEY uk_order_request (user_id, request_no)',
    'SELECT 1');
PREPARE request_key_statement FROM @request_key_sql;
EXECUTE request_key_statement;
DEALLOCATE PREPARE request_key_statement;

CREATE TABLE IF NOT EXISTS user_points_account (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    points INT NOT NULL DEFAULT 0,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_points_user (user_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS points_ledger (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    order_no VARCHAR(32) NOT NULL,
    points INT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_points_order (order_no),
    KEY idx_points_user_time (user_id, created_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS order_logistics (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    order_no VARCHAR(32) NOT NULL,
    order_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_logistics_order (order_no),
    KEY idx_logistics_user (user_id, created_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS order_notification (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    order_no VARCHAR(32) NOT NULL,
    user_id BIGINT NOT NULL,
    type VARCHAR(32) NOT NULL,
    content VARCHAR(255) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_notification_order_type (order_no, type),
    KEY idx_notification_user_time (user_id, created_at)
) ENGINE=InnoDB;

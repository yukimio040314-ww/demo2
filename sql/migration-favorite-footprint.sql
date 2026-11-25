USE mall;

-- 收藏：用户 + 商品唯一，重复收藏靠唯一键兜底为幂等
CREATE TABLE IF NOT EXISTS product_favorite (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_favorite_user_product (user_id, product_id),
    KEY idx_favorite_user_time (user_id, created_at)
) ENGINE=InnoDB;

-- 足迹：与原始行为记录 user_behavior 分开管理，这里只保留去重后的投影
CREATE TABLE IF NOT EXISTS product_footprint (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    view_count INT NOT NULL DEFAULT 1,
    last_viewed_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_footprint_user_product (user_id, product_id),
    KEY idx_footprint_user_time (user_id, last_viewed_at)
) ENGINE=InnoDB;

-- 个性化推荐开关：关闭后推荐退回热门榜，不再读取足迹
SET @personalization_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_user' AND COLUMN_NAME = 'personalization_enabled'
);
SET @personalization_sql = IF(@personalization_exists = 0,
    'ALTER TABLE sys_user ADD COLUMN personalization_enabled TINYINT NOT NULL DEFAULT 1 AFTER role',
    'SELECT 1');
PREPARE personalization_statement FROM @personalization_sql;
EXECUTE personalization_statement;
DEALLOCATE PREPARE personalization_statement;

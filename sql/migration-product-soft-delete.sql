USE mall;

-- 商品软删除：删除只置标记，行保留，历史订单与经营分析仍能 JOIN 到商品。
-- 可重复执行：列已存在时跳过 ALTER。
SET @column_exists := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = 'mall' AND TABLE_NAME = 'product' AND COLUMN_NAME = 'deleted'
);
SET @ddl := IF(@column_exists = 0,
    'ALTER TABLE product ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''软删除：1 已删除，历史订单与报表仍可关联'' AFTER status',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

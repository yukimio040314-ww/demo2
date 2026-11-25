-- 支付回调审计与防重放所需字段（幂等：列已存在时跳过，可重复执行）
-- 适用：MySQL 8，执行前请确认已执行 sql/schema.sql

SET @schema_name = DATABASE();

SET @ddl = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = @schema_name AND table_name = 'payment_record' AND column_name = 'fail_reason') = 0,
    'ALTER TABLE payment_record
       ADD COLUMN callback_at DATETIME NULL COMMENT ''最近一次回调处理时间'' AFTER paid_at,
       ADD COLUMN callback_count INT NOT NULL DEFAULT 0 COMMENT ''回调累计到达次数'' AFTER callback_at,
       ADD COLUMN fail_reason VARCHAR(255) NULL COMMENT ''最近一次回调失败原因'' AFTER callback_count,
       ADD COLUMN raw_payload VARCHAR(512) NULL COMMENT ''签名原文快照（不含密钥）'' AFTER fail_reason',
    'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 回滚说明：DROP COLUMN raw_payload, fail_reason, callback_count, callback_at;
-- 新增列均为可空或带默认值，旧代码不受影响，可安全先加列再上线新代码。

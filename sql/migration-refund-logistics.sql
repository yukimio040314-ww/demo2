USE mall;

-- 退款回写订单：售后审核通过后，订单自身也要能看出"退了多少钱"，
-- 否则订单列表仍显示"已支付"，与退款流水对不上。
-- 可重复执行：列已存在时跳过。
SET @has_refund_status := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = 'mall' AND TABLE_NAME = 'trade_order' AND COLUMN_NAME = 'refund_status'
);
SET @ddl := IF(@has_refund_status = 0,
    'ALTER TABLE trade_order ADD COLUMN refund_status VARCHAR(16) NOT NULL DEFAULT ''NONE'' COMMENT ''NONE 无退款 / PARTIAL 部分退款 / FULL 全额退款'' AFTER payment_status',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @has_refunded_amount := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = 'mall' AND TABLE_NAME = 'trade_order' AND COLUMN_NAME = 'refunded_amount'
);
SET @ddl := IF(@has_refunded_amount = 0,
    'ALTER TABLE trade_order ADD COLUMN refunded_amount DECIMAL(12,2) NOT NULL DEFAULT 0.00 COMMENT ''已退款金额，累加自退款流水'' AFTER refund_status',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 物流：发货时写入承运商、运单号与发货时间；确认收货时置 DELIVERED。
SET @has_carrier := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = 'mall' AND TABLE_NAME = 'order_logistics' AND COLUMN_NAME = 'carrier'
);
SET @ddl := IF(@has_carrier = 0,
    'ALTER TABLE order_logistics ADD COLUMN carrier VARCHAR(32) COMMENT ''承运商'' AFTER status',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @has_tracking_no := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = 'mall' AND TABLE_NAME = 'order_logistics' AND COLUMN_NAME = 'tracking_no'
);
SET @ddl := IF(@has_tracking_no = 0,
    'ALTER TABLE order_logistics ADD COLUMN tracking_no VARCHAR(64) COMMENT ''运单号'' AFTER carrier',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @has_shipped_at := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = 'mall' AND TABLE_NAME = 'order_logistics' AND COLUMN_NAME = 'shipped_at'
);
SET @ddl := IF(@has_shipped_at = 0,
    'ALTER TABLE order_logistics ADD COLUMN shipped_at DATETIME COMMENT ''发货时间'' AFTER tracking_no',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

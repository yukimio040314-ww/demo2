-- B04 优惠券：建表 + 订单金额字段
-- 幂等：表/列已存在时跳过，可重复执行
-- 适用：MySQL 8，执行前请确认已执行 sql/schema.sql、sql/migration-audit-invoice.sql
--
-- 金额口径（见《毕设业务扩展设计方案》5.4）：
--   商品原价金额 G → 券优惠 D → 应付 P = G − D（首期运费 F = 0）
--   trade_order.total_amount 存的是应付 P（支付回调按它校验金额），
--   原价与优惠分别存 original_amount / discount_amount，保证对账与退款可追溯。

SET @schema_name = DATABASE();

-- ---------------------------------------------------------------- 优惠券模板
SET @ddl = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.tables
      WHERE table_schema = @schema_name AND table_name = 'coupon') = 0,
    'CREATE TABLE coupon (
       id BIGINT PRIMARY KEY AUTO_INCREMENT,
       seller_id BIGINT NOT NULL COMMENT ''发行商家'',
       name VARCHAR(64) NOT NULL COMMENT ''券名称，如"满 150 减 30"'',
       threshold_amount DECIMAL(12,2) NOT NULL COMMENT ''使用门槛，按优惠前适用金额计算'',
       discount_amount DECIMAL(12,2) NOT NULL COMMENT ''固定优惠额'',
       total_quantity INT NOT NULL COMMENT ''发行总量'',
       claimed_quantity INT NOT NULL DEFAULT 0 COMMENT ''已领取数量，原子递增'',
       per_user_limit INT NOT NULL DEFAULT 1 COMMENT ''每人限领张数'',
       start_at DATETIME NOT NULL,
       end_at DATETIME NOT NULL,
       status TINYINT NOT NULL DEFAULT 1 COMMENT ''0 停用 / 1 发放中'',
       created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
       updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
       KEY idx_coupon_seller (seller_id, status),
       KEY idx_coupon_status_time (status, start_at, end_at)
     ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT=''优惠券模板（店铺满减券）''',
    'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------- 用户持有券
SET @ddl = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.tables
      WHERE table_schema = @schema_name AND table_name = 'user_coupon') = 0,
    'CREATE TABLE user_coupon (
       id BIGINT PRIMARY KEY AUTO_INCREMENT,
       coupon_id BIGINT NOT NULL,
       user_id BIGINT NOT NULL,
       claim_seq INT NOT NULL DEFAULT 1 COMMENT ''同一用户第几次领取，配合唯一键防重复提交'',
       status VARCHAR(16) NOT NULL DEFAULT ''AVAILABLE'' COMMENT ''AVAILABLE/LOCKED/USED/EXPIRED'',
       order_id BIGINT NULL COMMENT ''锁定或核销该券的订单'',
       order_no VARCHAR(32) NULL,
       received_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
       used_at DATETIME NULL,
       expire_at DATETIME NOT NULL COMMENT ''与券模板结束时间一致，锁定后不再延长'',
       UNIQUE KEY uk_user_coupon_claim (coupon_id, user_id, claim_seq),
       KEY idx_user_coupon_user (user_id, status, expire_at),
       KEY idx_user_coupon_order (order_id)
     ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT=''用户持有券（状态机 AVAILABLE→LOCKED→USED）''',
    'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ------------------------------------------------- 订单金额快照与所用券（4 列）
SET @ddl = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = @schema_name AND table_name = 'trade_order' AND column_name = 'original_amount') = 0,
    'ALTER TABLE trade_order ADD COLUMN original_amount DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT ''优惠前商品金额'' AFTER address_id',
    'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = @schema_name AND table_name = 'trade_order' AND column_name = 'discount_amount') = 0,
    'ALTER TABLE trade_order ADD COLUMN discount_amount DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT ''券优惠金额'' AFTER original_amount',
    'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = @schema_name AND table_name = 'trade_order' AND column_name = 'user_coupon_id') = 0,
    'ALTER TABLE trade_order ADD COLUMN user_coupon_id BIGINT NULL COMMENT ''使用的用户券 ID'' AFTER discount_amount',
    'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = @schema_name AND table_name = 'trade_order' AND column_name = 'coupon_name') = 0,
    'ALTER TABLE trade_order ADD COLUMN coupon_name VARCHAR(64) NULL COMMENT ''券名称快照，券模板改名后仍可追溯'' AFTER user_coupon_id',
    'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 历史订单：原价 = 应付，优惠 = 0，保证旧数据口径一致
UPDATE trade_order SET original_amount = total_amount WHERE original_amount = 0 AND total_amount > 0;

-- 回滚（谨慎，会丢失券数据）：
-- ALTER TABLE trade_order DROP COLUMN coupon_name, DROP COLUMN user_coupon_id,
--   DROP COLUMN discount_amount, DROP COLUMN original_amount;
-- DROP TABLE IF EXISTS user_coupon;
-- DROP TABLE IF EXISTS coupon;

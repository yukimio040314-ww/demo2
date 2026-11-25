-- R01 操作审计 + C01 电子发票：建表脚本
-- 幂等：表已存在时跳过，可重复执行；只新增表，不修改既有表结构
-- 适用：MySQL 8，执行前请确认已执行 sql/schema.sql

SET @schema_name = DATABASE();

-- ---------------------------------------------------------------- 审计日志
SET @ddl = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.tables
      WHERE table_schema = @schema_name AND table_name = 'audit_log') = 0,
    'CREATE TABLE audit_log (
       id BIGINT PRIMARY KEY AUTO_INCREMENT,
       actor_id BIGINT NOT NULL COMMENT ''操作人 ID'',
       actor_role VARCHAR(16) NOT NULL COMMENT ''操作人角色快照'',
       action VARCHAR(64) NOT NULL COMMENT ''动作编码，如 PRODUCT_APPROVE'',
       target_type VARCHAR(32) NULL COMMENT ''目标类型，如 PRODUCT/ORDER/AFTER_SALE'',
       target_id VARCHAR(64) NULL COMMENT ''目标主键'',
       detail VARCHAR(1024) NULL COMMENT ''变更摘要，仅存白名单字段'',
       ip VARCHAR(64) NULL,
       user_agent VARCHAR(255) NULL,
       trace_id VARCHAR(64) NULL,
       prev_hash CHAR(64) NULL COMMENT ''前一条记录的 hash'',
       hash CHAR(64) NOT NULL COMMENT ''本条记录摘要，形成链式校验'',
       created_at DATETIME NOT NULL,
       KEY idx_actor_time (actor_id, created_at),
       KEY idx_target (target_type, target_id),
       KEY idx_action_time (action, created_at)
     ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT=''操作审计日志（哈希链防篡改）''',
    'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ------------------------------------------------------- 审计哈希链头（单行）
SET @ddl = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.tables
      WHERE table_schema = @schema_name AND table_name = 'audit_chain_head') = 0,
    'CREATE TABLE audit_chain_head (
       id TINYINT PRIMARY KEY,
       last_hash CHAR(64) NOT NULL DEFAULT '''',
       last_id BIGINT NOT NULL DEFAULT 0
     ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT=''审计哈希链头，单行加锁保证串行''',
    'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 初始链头：空串表示链尚未开始
INSERT INTO audit_chain_head (id, last_hash, last_id)
SELECT 1, '', 0 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM audit_chain_head WHERE id = 1);

-- ---------------------------------------------------------------- 电子发票
SET @ddl = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.tables
      WHERE table_schema = @schema_name AND table_name = 'invoice') = 0,
    'CREATE TABLE invoice (
       id BIGINT PRIMARY KEY AUTO_INCREMENT,
       order_id BIGINT NOT NULL,
       order_no VARCHAR(32) NOT NULL,
       user_id BIGINT NOT NULL,
       type TINYINT NOT NULL COMMENT ''1 个人 2 企业'',
       title VARCHAR(128) NOT NULL COMMENT ''发票抬头'',
       tax_no VARCHAR(32) NULL COMMENT ''企业税号，个人票为空'',
       amount DECIMAL(12,2) NOT NULL COMMENT ''开票金额，取订单实付快照'',
       email VARCHAR(128) NULL COMMENT ''接收邮箱'',
       status VARCHAR(16) NOT NULL COMMENT ''APPLIED/ISSUED/REJECTED/VOIDED'',
       invoice_no VARCHAR(64) NULL COMMENT ''发票号，开具后生成'',
       issued_at DATETIME NULL,
       reject_reason VARCHAR(255) NULL,
       void_reason VARCHAR(255) NULL,
       created_at DATETIME NOT NULL,
       updated_at DATETIME NULL,
       UNIQUE KEY uk_order (order_id) COMMENT ''一单一票，并发重复申请由唯一键兜底'',
       UNIQUE KEY uk_invoice_no (invoice_no),
       KEY idx_user (user_id, created_at),
       KEY idx_status (status, created_at)
     ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT=''电子发票申请与开具''',
    'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 回滚说明：
--   DROP TABLE invoice; DROP TABLE audit_chain_head; DROP TABLE audit_log;
-- 三张表均为新增，不涉及既有表变更，旧代码不受影响。

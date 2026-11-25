-- B04 优惠券：删除能力（软删除标记）
-- 幂等：列已存在时跳过，可重复执行
-- 适用：MySQL 8，执行前请确认已执行 sql/migration-coupon.sql
--
-- 语义：
--   商家删除券时按“是否已被领取”分流
--     · 无人领取 → 物理删除，数据干净且不影响任何历史记录
--     · 已有人领取 → 只写 deleted_at，模板从商家列表与领券中心消失，
--       但用户手里的券仍可继续使用到过期（保证已发权益与历史订单不失联）
--   注意：deleted_at 不改变 status。要作废已发出去的券，走“停用”（status = 0），
--        二者语义不同：删除只是不再对外发放，停用是立即禁止使用。

SET @ddl = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.columns
      WHERE table_schema = DATABASE() AND table_name = 'coupon' AND column_name = 'deleted_at') = 0,
    'ALTER TABLE coupon ADD COLUMN deleted_at DATETIME NULL COMMENT ''软删除时间，非空表示已从商家列表与领券中心移除'' AFTER updated_at',
    'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 商家列表与领券中心都会带 deleted_at IS NULL 过滤，补索引避免全表扫
SET @ddl = (SELECT IF(
    (SELECT COUNT(*) FROM information_schema.statistics
      WHERE table_schema = DATABASE() AND table_name = 'coupon' AND index_name = 'idx_coupon_deleted') = 0,
    'ALTER TABLE coupon ADD KEY idx_coupon_deleted (seller_id, deleted_at)',
    'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 回滚：
-- ALTER TABLE coupon DROP KEY idx_coupon_deleted, DROP COLUMN deleted_at;

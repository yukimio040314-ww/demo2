-- 演示优惠券（可选）：让领券与结算试算在空库上也能立刻演示
-- 幂等：固定主键 1-3 + INSERT IGNORE
-- 回滚：DELETE FROM user_coupon WHERE coupon_id BETWEEN 1 AND 3; DELETE FROM coupon WHERE id BETWEEN 1 AND 3;
-- 注意：seller_id = 2（种子商家账号），执行前请确认该账号存在。

INSERT IGNORE INTO coupon
    (id, seller_id, name, threshold_amount, discount_amount, total_quantity, claimed_quantity, per_user_limit, start_at, end_at, status)
VALUES
    (1, 2, '满 99 减 10', 99.00, 10.00, 200, 0, 2, '2026-11-01 00:00:00', '2027-01-31 23:59:59', 1),
    (2, 2, '满 300 减 50', 300.00, 50.00, 100, 0, 1, '2026-11-01 00:00:00', '2027-01-31 23:59:59', 1),
    (3, 2, '满 600 减 120', 600.00, 120.00, 50, 0, 1, '2026-11-01 00:00:00', '2027-01-31 23:59:59', 1);

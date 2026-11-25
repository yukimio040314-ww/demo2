-- 库存从商品表剥离为独立表（方案 A：库存跟着下单事务走）
-- 变更后：product_stock 是库存与销量的权威数据，下单/取消/支付只操作它；
--        product.stock / product.sales 降级为读模型，由 StockService 在同一事务内同步投影。
-- 可重复执行：建表用 IF NOT EXISTS，回填用 INSERT IGNORE，不会覆盖已被扣减的库存。

CREATE TABLE IF NOT EXISTS product_stock (
    product_id BIGINT NOT NULL COMMENT '商品ID，与 product.id 一一对应',
    stock INT NOT NULL DEFAULT 0 COMMENT '可售库存，扣减以 stock >= 数量 为条件',
    sales INT NOT NULL DEFAULT 0 COMMENT '累计销量，支付成功时累加',
    version INT NOT NULL DEFAULT 0 COMMENT '库存变更序号，每次扣减/回补 +1',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品库存（权威数据）';

-- 已有商品回填一次；已有库存行保持原值，避免重跑脚本把扣减过的库存重置回去
INSERT IGNORE INTO product_stock (product_id, stock, sales)
SELECT id, IFNULL(stock, 0), IFNULL(sales, 0) FROM product;

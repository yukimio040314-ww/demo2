-- B05 交易评价与商家回复
-- 幂等：可重复执行。回滚：DROP TABLE IF EXISTS product_review;
-- 说明：订单明细维度一单一评，order_item_id 唯一键是防重复提交的最终保证。
CREATE TABLE IF NOT EXISTS product_review (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    order_id      BIGINT       NOT NULL COMMENT '订单ID',
    order_item_id BIGINT       NOT NULL COMMENT '订单明细ID，一明细一条首评',
    product_id    BIGINT       NOT NULL COMMENT '商品ID',
    user_id       BIGINT       NOT NULL COMMENT '评价人，匿名展示时仍保留归属',
    seller_id     BIGINT       NOT NULL COMMENT '商品所属商家，用于回复归属校验',
    rating        TINYINT      NOT NULL COMMENT '1~5 星',
    content       VARCHAR(500) NOT NULL COMMENT '评价正文',
    anonymous     TINYINT      NOT NULL DEFAULT 0 COMMENT '1=匿名展示',
    status        VARCHAR(16)  NOT NULL DEFAULT 'VISIBLE' COMMENT 'VISIBLE / HIDDEN',
    hide_reason   VARCHAR(200) NULL COMMENT '隐藏原因，低评分不构成隐藏理由',
    reply_content VARCHAR(500) NULL COMMENT '商家回复，仅一次',
    reply_at      DATETIME     NULL,
    append_content VARCHAR(500) NULL COMMENT '买家追评，仅一次',
    append_at     DATETIME     NULL,
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_review_item (order_item_id),
    KEY idx_review_product (product_id, status, id),
    KEY idx_review_seller (seller_id, status, id),
    KEY idx_review_user (user_id, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='商品评价';

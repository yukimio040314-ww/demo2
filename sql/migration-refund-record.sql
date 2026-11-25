USE mall;

-- 退款流水：售后审核通过即产生一笔，售后单号唯一键保证"一单一笔"幂等。
-- 经营分析的退款额一律读这张表，不再从售后状态反推。
CREATE TABLE IF NOT EXISTS refund_record (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    refund_no VARCHAR(64) NOT NULL COMMENT '对外退款单号',
    after_sale_no VARCHAR(64) NOT NULL COMMENT '来源售后单号，唯一',
    order_id BIGINT NOT NULL,
    order_no VARCHAR(32) NOT NULL,
    user_id BIGINT NOT NULL,
    seller_id BIGINT COMMENT '订单所属商家，单一商家订单才有值',
    type VARCHAR(16) NOT NULL COMMENT 'REFUND 仅退款 / RETURN 退货退款',
    amount DECIMAL(12,2) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'SUCCESS' COMMENT 'SUCCESS / FAILED',
    channel VARCHAR(32) NOT NULL DEFAULT 'MOCK' COMMENT '退款渠道，演示环境为 MOCK',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_refund_after_sale (after_sale_no),
    KEY idx_refund_order (order_id),
    KEY idx_refund_seller_time (seller_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='退款流水';

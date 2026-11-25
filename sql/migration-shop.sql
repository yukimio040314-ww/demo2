USE mall;

-- 店铺入驻：用户提交申请，管理员审核通过后把 sys_user.role 从 BUYER 升级为 SELLER。
-- 一个用户只保留一条记录，被拒后重新申请复用同一行，避免同一人堆多条申请。
CREATE TABLE IF NOT EXISTS shop (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    seller_id BIGINT NOT NULL COMMENT '申请人，一个用户只保留一条申请记录',
    name VARCHAR(64) NOT NULL COMMENT '店铺名称',
    description VARCHAR(255) COMMENT '店铺简介',
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING 待审核 / ACTIVE 已开通 / REJECTED 已拒绝',
    audit_remark VARCHAR(255) COMMENT '审核备注，拒绝时填写原因',
    audited_by BIGINT,
    audited_at DATETIME,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_shop_seller (seller_id),
    KEY idx_shop_status (status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='店铺入驻申请';

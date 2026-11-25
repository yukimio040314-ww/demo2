-- 商品结构化参数：支撑"可核对的对比表"与 Agent 的事实基准
-- 可重复执行：表 / 索引均已用 information_schema 守卫

USE mall;

CREATE TABLE IF NOT EXISTS product_spec (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    product_id        BIGINT       NOT NULL COMMENT '商品ID',
    spec_key          VARCHAR(32)  NOT NULL COMMENT '参数名，如 续航 / 降噪深度',
    spec_value        VARCHAR(64)  NOT NULL COMMENT '参数值（统一存字符串，比较时按方向解析数值）',
    unit              VARCHAR(16)  DEFAULT NULL COMMENT '单位，如 小时 / g / dB',
    compare_direction VARCHAR(16)  NOT NULL DEFAULT 'NONE'
                      COMMENT '比较方向：HIGHER_BETTER / LOWER_BETTER / NONE（仅展示不判优）',
    sort_no           INT          NOT NULL DEFAULT 0 COMMENT '展示顺序',
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_product_spec (product_id, spec_key),
    KEY idx_spec_key (spec_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '商品结构化参数';

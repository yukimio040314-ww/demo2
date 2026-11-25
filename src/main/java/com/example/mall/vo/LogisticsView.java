package com.example.mall.vo;

import java.time.LocalDateTime;

/**
 * 订单物流：只描述真实发生的节点，不做轨迹伪造。
 *
 * @param status    SHIPPED 已发货 / DELIVERED 已签收
 * @param trackingNo 运单号，演示环境由系统生成
 */
public record LogisticsView(String orderNo, String carrier, String trackingNo, String status, LocalDateTime shippedAt) { }

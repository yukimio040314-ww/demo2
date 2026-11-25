package com.example.mall.vo;

import java.math.BigDecimal;

/**
 * Agent 下单确认结果。前端据此刷新购物车、提示订单号，并在支付未完成时引导到订单页。
 *
 * @param paid   是否已完成支付（演示支付关闭、或支付失败时为 false）
 * @param message 给用户看的下一步说明，包含失败原因
 */
public record AgentOrderView(String orderNo, Long orderId, String status, String paymentStatus,
                             BigDecimal totalAmount, boolean paid, String message) { }

package com.example.mall.mq;

import java.math.BigDecimal;

public record OrderEvent(String requestNo, String orderNo, Long orderId, Long userId,
                         BigDecimal totalAmount, String paymentStatus) { }

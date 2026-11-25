package com.example.mall.service;

import com.example.mall.entity.TradeOrder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
public class OrderTimeoutService {
    private final OrderService orderService;
    private final long timeoutMinutes;

    public OrderTimeoutService(OrderService orderService, @Value("${mall.order.unpaid-timeout-minutes:30}") long timeoutMinutes) {
        this.orderService = orderService;
        this.timeoutMinutes = Math.max(1, timeoutMinutes);
    }

    @Scheduled(fixedDelayString = "${mall.order.close-scan-delay-ms:60000}")
    public void closeExpiredOrders() {
        LocalDateTime deadline = LocalDateTime.now().minusMinutes(timeoutMinutes);
        for (TradeOrder order : orderService.expiredUnpaid(deadline)) orderService.closeExpired(order.getId());
    }
}

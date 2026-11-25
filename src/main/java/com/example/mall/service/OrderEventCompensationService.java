package com.example.mall.service;

import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.TradeOrderMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
@ConditionalOnProperty(prefix = "mall.rocketmq", name = "enabled", havingValue = "true")
public class OrderEventCompensationService {
    private final TradeOrderMapper orderMapper;
    private final OrderTransactionPublisher publisher;
    private final long lookbackHours;

    public OrderEventCompensationService(TradeOrderMapper orderMapper, OrderTransactionPublisher publisher,
                                         @Value("${mall.rocketmq.compensation-lookback-hours:24}") long lookbackHours) {
        this.orderMapper = orderMapper;
        this.publisher = publisher;
        this.lookbackHours = Math.max(1, lookbackHours);
    }

    @Scheduled(fixedDelayString = "${mall.rocketmq.compensation-delay-ms:300000}")
    public void republishRecentOrders() {
        for (TradeOrder order : orderMapper.selectRecent(LocalDateTime.now().minusHours(lookbackHours))) {
            publisher.republish(order);
        }
    }
}

package com.example.mall.mq;

import com.example.mall.service.OrderEventSupport;
import com.example.mall.service.OrderSideEffectService;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "mall.rocketmq", name = "enabled", havingValue = "true")
@RocketMQMessageListener(topic = "${mall.rocketmq.transaction-topic:mall-order-transaction}", selectorExpression = "ORDER_CREATED", consumerGroup = "mall-order-notification")
public class OrderNotificationConsumer implements RocketMQListener<String> {
    private final OrderEventSupport eventSupport;
    private final OrderSideEffectService sideEffectService;

    public OrderNotificationConsumer(OrderEventSupport eventSupport, OrderSideEffectService sideEffectService) {
        this.eventSupport = eventSupport;
        this.sideEffectService = sideEffectService;
    }

    @Override
    public void onMessage(String payload) {
        sideEffectService.createNotification(eventSupport.parse(payload));
    }
}

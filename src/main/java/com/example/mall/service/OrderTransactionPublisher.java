package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mq.OrderCreateCommand;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(prefix = "mall.rocketmq", name = "enabled", havingValue = "true")
public class OrderTransactionPublisher {
    private final RocketMQTemplate rocketMQTemplate;
    private final ObjectMapper objectMapper;
    private final OrderTransactionalService transactionalService;
    private final String topic;

    public OrderTransactionPublisher(RocketMQTemplate rocketMQTemplate, ObjectMapper objectMapper,
                                     OrderTransactionalService transactionalService,
                                     @Value("${mall.rocketmq.transaction-topic:mall-order-transaction}") String topic) {
        this.rocketMQTemplate = rocketMQTemplate;
        this.objectMapper = objectMapper;
        this.transactionalService = transactionalService;
        this.topic = topic;
    }

    public TradeOrder send(OrderCreateCommand command) {
        try {
            Message<String> message = MessageBuilder.withPayload(objectMapper.writeValueAsString(command))
                    .setHeader(RocketMQHeaders.KEYS, command.requestNo()).build();
            TransactionSendResult result = rocketMQTemplate.sendMessageInTransaction(topic + ":ORDER_CREATED", message, command);
            if (result == null || result.getLocalTransactionState() == LocalTransactionState.ROLLBACK_MESSAGE) {
                throw new BusinessException(503, "订单事务消息未提交，请稍后重试");
            }
            TradeOrder order = transactionalService.findByRequestNo(command.userId(), command.requestNo());
            if (order == null) throw new BusinessException(503, "订单正在处理中，请稍后查询");
            return order;
        } catch (JsonProcessingException exception) {
            throw new BusinessException(500, "订单消息序列化失败");
        }
    }

    public void republish(TradeOrder order) {
        try {
            OrderCreateCommand command = new OrderCreateCommand(order.getRequestNo(), order.getUserId(), order.getAddressId(), order.getRemark(), order.getUserCouponId(), java.util.List.of());
            Message<String> message = MessageBuilder.withPayload(objectMapper.writeValueAsString(command))
                    .setHeader(RocketMQHeaders.KEYS, command.requestNo()).build();
            rocketMQTemplate.syncSend(topic + ":ORDER_CREATED", message, 3000);
        } catch (Exception exception) {
            throw new IllegalStateException("order event compensation failed", exception);
        }
    }
}

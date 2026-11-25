package com.example.mall.service;

import com.example.mall.mq.OrderCreateCommand;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.spring.annotation.RocketMQTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionState;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.Message;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "mall.rocketmq", name = "enabled", havingValue = "true")
@RocketMQTransactionListener
public class OrderTransactionListener implements RocketMQLocalTransactionListener {
    private final ObjectMapper objectMapper;
    private final OrderTransactionalService transactionalService;

    public OrderTransactionListener(ObjectMapper objectMapper, OrderTransactionalService transactionalService) {
        this.objectMapper = objectMapper;
        this.transactionalService = transactionalService;
    }

    @Override
    public RocketMQLocalTransactionState executeLocalTransaction(Message message, Object arg) {
        try {
            OrderCreateCommand command = arg instanceof OrderCreateCommand value ? value : read(message);
            transactionalService.create(command);
            return RocketMQLocalTransactionState.COMMIT;
        } catch (Exception exception) {
            return RocketMQLocalTransactionState.ROLLBACK;
        }
    }

    @Override
    public RocketMQLocalTransactionState checkLocalTransaction(Message message) {
        try {
            OrderCreateCommand command = read(message);
            return transactionalService.findByRequestNo(command.userId(), command.requestNo()) == null
                    ? RocketMQLocalTransactionState.ROLLBACK : RocketMQLocalTransactionState.COMMIT;
        } catch (Exception exception) {
            return RocketMQLocalTransactionState.UNKNOWN;
        }
    }

    private OrderCreateCommand read(Message message) throws Exception {
        return objectMapper.readValue(String.valueOf(message.getPayload()), OrderCreateCommand.class);
    }
}

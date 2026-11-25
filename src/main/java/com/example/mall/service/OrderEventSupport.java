package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.TradeOrderMapper;
import com.example.mall.mq.OrderCreateCommand;
import com.example.mall.mq.OrderEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

@Service
public class OrderEventSupport {
    private final ObjectMapper objectMapper;
    private final TradeOrderMapper orderMapper;

    public OrderEventSupport(ObjectMapper objectMapper, TradeOrderMapper orderMapper) {
        this.objectMapper = objectMapper;
        this.orderMapper = orderMapper;
    }

    public OrderEvent parse(String payload) {
        try {
            OrderCreateCommand command = objectMapper.readValue(payload, OrderCreateCommand.class);
            TradeOrder order = orderMapper.selectOne(new LambdaQueryWrapper<TradeOrder>()
                    .eq(TradeOrder::getUserId, command.userId()).eq(TradeOrder::getRequestNo, command.requestNo()));
            if (order == null) throw new IllegalStateException("order is not committed yet");
            return new OrderEvent(command.requestNo(), order.getOrderNo(), order.getId(), order.getUserId(), order.getTotalAmount(), order.getPaymentStatus());
        } catch (Exception exception) {
            throw new IllegalStateException("invalid order event", exception);
        }
    }
}

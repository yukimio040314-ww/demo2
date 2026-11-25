package com.example.mall.service;

import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.NotificationMapper;
import com.example.mall.mapper.PointsMapper;
import com.example.mall.mq.OrderEvent;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 订单副作用：积分与站内消息。物流在发货时由 LogisticsService 写入，不在这里提前占位。
 *
 * <p>这些写入都靠唯一键幂等（积分按订单号、消息按订单号 + 类型），所以既能由 RocketMQ 消费者异步执行，
 * 也能在 MQ 关闭时由主流程同步补一次——两种模式结果一致，不会重复发放。</p>
 */
@Service
public class OrderSideEffectService {
    /** 消费 10 元得 1 积分，向下取整。 */
    private static final BigDecimal YUAN_PER_POINT = BigDecimal.TEN;

    private final PointsMapper pointsMapper;
    private final NotificationMapper notificationMapper;

    public OrderSideEffectService(PointsMapper pointsMapper, NotificationMapper notificationMapper) {
        this.pointsMapper = pointsMapper;
        this.notificationMapper = notificationMapper;
    }

    /** MQ 路径入口：事件携带的订单可能还没支付，未支付不发积分。 */
    @Transactional
    public void awardPoints(OrderEvent event) {
        if (!"PAID".equals(event.paymentStatus())) return;
        awardPoints(event.userId(), event.orderNo(), event.totalAmount());
    }

    @Transactional
    public void awardPoints(Long userId, String orderNo, BigDecimal totalAmount) {
        if (userId == null || orderNo == null || totalAmount == null) return;
        int points = totalAmount.divide(YUAN_PER_POINT, 0, RoundingMode.DOWN).intValue();
        if (points <= 0) return;
        if (pointsMapper.insertLedger(userId, orderNo, points) == 1) {
            pointsMapper.increaseBalance(userId, points);
        }
    }

    @Transactional
    public void createNotification(OrderEvent event) {
        notifyCreated(event.orderNo(), event.userId());
    }

    /** 支付成功：发积分 + 一条到账消息。支付回调重复投递不会重复发放。 */
    @Transactional
    public void onPaid(TradeOrder order) {
        awardPoints(order.getUserId(), order.getOrderNo(), order.getTotalAmount());
        notificationMapper.create(order.getOrderNo(), order.getUserId(), "ORDER_PAID",
                "订单 " + order.getOrderNo() + " 已支付成功，商家将尽快发货");
    }

    /** 下单成功：站内消息。MQ 开启时消费者也会写，唯一键保证只留一条。 */
    public void onCreated(TradeOrder order) {
        notifyCreated(order.getOrderNo(), order.getUserId());
    }

    private void notifyCreated(String orderNo, Long userId) {
        notificationMapper.create(orderNo, userId, "ORDER_CREATED",
                "订单 " + orderNo + " 已创建，请及时完成支付");
    }
}

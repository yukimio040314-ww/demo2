package com.example.mall.service;

import com.example.mall.entity.OrderNotification;
import com.example.mall.mapper.NotificationMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/** 站内消息：订单创建、支付成功等事件落表后，用户在这里查看与标记已读。 */
@Service
public class NotificationService {
    private static final int MAX_LIMIT = 50;

    private final NotificationMapper notificationMapper;

    public NotificationService(NotificationMapper notificationMapper) {
        this.notificationMapper = notificationMapper;
    }

    public record Item(Long id, String orderNo, String type, String content, boolean read,
                       LocalDateTime createdAt) { }

    public record Inbox(long unread, List<Item> items) { }

    public Inbox inbox(Long userId, int limit) {
        int size = Math.min(Math.max(1, limit), MAX_LIMIT);
        return new Inbox(notificationMapper.unreadCount(userId),
                notificationMapper.list(userId, size).stream().map(NotificationService::toItem).toList());
    }

    public void markRead(Long userId, Long id) {
        notificationMapper.markRead(id, userId);
    }

    public int markAllRead(Long userId) {
        return notificationMapper.markAllRead(userId);
    }

    private static Item toItem(OrderNotification row) {
        return new Item(row.getId(), row.getOrderNo(), row.getType(), row.getContent(),
                !"PENDING".equals(row.getStatus()), row.getCreatedAt());
    }
}

package com.example.mall.vo;

import java.time.LocalDateTime;

/**
 * 评价展示结构。
 *
 * @param nickname 已脱敏的展示昵称；匿名评价固定为"匿名用户"，不泄露账号资料
 * @param mine     是否为当前登录用户所发，用于前端决定是否显示追评入口
 */
public record ReviewView(Long id, Long orderId, Long productId, Integer rating, String content, String nickname,
                         boolean anonymous, boolean mine, String status, String hideReason,
                         String replyContent, LocalDateTime replyAt,
                         String appendContent, LocalDateTime appendAt, LocalDateTime createdAt) {
}

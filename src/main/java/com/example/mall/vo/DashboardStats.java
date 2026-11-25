package com.example.mall.vo;

import java.math.BigDecimal;

/**
 * 平台概览。{@code revenue} 保留原字段含义（已支付订单实收），退款与净收入在 {@code analytics} 里，
 * 避免前端旧卡片的口径被悄悄改掉。
 */
public record DashboardStats(long users, long sellers, long products, long orders, BigDecimal revenue,
                             ReportViews.Analytics analytics) { }

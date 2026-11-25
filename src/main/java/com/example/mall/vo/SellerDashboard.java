package com.example.mall.vo;

/** 商家工作台看板：基础计数 + 经营分析（实收/退款/净收入/TOP 商品/7 天走势）。 */
public record SellerDashboard(long products, long onlineProducts, long pendingOrders, long shippedOrders,
                              ReportViews.Analytics analytics) { }

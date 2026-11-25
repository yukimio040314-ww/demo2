package com.example.mall.vo;

import java.math.BigDecimal;
import java.util.List;

/** 经营分析用的公共返回结构，商家看板与平台看板共用一份口径。 */
public final class ReportViews {

    /** 一天的成交或退款：前端按 day 顺序画趋势。 */
    public record DailyStat(String day, BigDecimal amount, long orders) { }

    /** 单品销售：商家看板的 TOP 榜。 */
    public record ProductSales(Long productId, String productName, long quantity, BigDecimal amount) { }

    /** 实收 − 实退 = 净收入；净收入和各项金额都在服务端算好，前端只展示。 */
    public record Analytics(BigDecimal paidAmount, BigDecimal refundAmount, BigDecimal netAmount,
                            long paidOrders, long refundCount,
                            List<DailyStat> salesTrend, List<DailyStat> refundTrend,
                            List<ProductSales> topProducts) { }

    private ReportViews() {
    }
}

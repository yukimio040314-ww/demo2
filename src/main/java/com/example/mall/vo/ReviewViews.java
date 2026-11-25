package com.example.mall.vo;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 评价相关的组合返回结构，避免为一次查询新增多个顶层文件。 */
public final class ReviewViews {
    private ReviewViews() {
    }

    public record Bucket(int rating, long total) {
    }

    /** 商品口碑：只统计可见首评，追评与商家回复不重复计数。 */
    public record Summary(long total, BigDecimal average, List<Bucket> distribution) {
    }

    public record Page(Summary summary, com.example.mall.common.PageResult<ReviewView> records) {
    }

    /** 一个被集中提到的要点：label 是标签，mentions 是提及条数，quote 是原文摘录。 */
    public record Topic(String label, long mentions, String quote) {
    }

    /**
     * 评价摘要：按好评/差评分别聚出要点。
     *
     * <p>analyzed 是实际参与统计的评价条数（有上限），summary 是据此拼出的一句话，</p>
     * <p>两者都可复核——不涉及模型生成的自由文本。</p>
     */
    public record Insight(String summary, long analyzed, List<Topic> pros, List<Topic> cons) {
    }

    /** 待评价的订单明细。 */
    public record Pending(Long orderItemId, Long orderId, String orderNo, Long productId,
                          String productName, String productImage, BigDecimal amount, LocalDateTime completedAt) {
    }

    public record Mine(List<Pending> pending, List<ReviewView> posted) {
    }
}

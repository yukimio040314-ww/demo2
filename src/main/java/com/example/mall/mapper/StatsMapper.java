package com.example.mall.mapper;

import lombok.Data;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 经营分析用的聚合查询。
 *
 * <p>订单与退款都按"实收/实退"口径统计：实收取已支付订单的 {@code total_amount}，
 * 实退取退款流水。订单限单商家，所以按卖家过滤用 EXISTS 子查询即可，不会因多明细重复计数。</p>
 */
@Mapper
public interface StatsMapper {

    String SELLER_MATCH = "EXISTS (SELECT 1 FROM order_item oi JOIN product p ON p.id = oi.product_id "
            + "WHERE oi.order_id = o.id AND p.seller_id = #{sellerId})";

    @Select("SELECT COALESCE(SUM(o.total_amount), 0) FROM trade_order o "
            + "WHERE o.payment_status = 'PAID' AND " + SELLER_MATCH)
    BigDecimal paidAmountOfSeller(@Param("sellerId") Long sellerId);

    @Select("SELECT COUNT(*) FROM trade_order o WHERE o.payment_status = 'PAID' AND " + SELLER_MATCH)
    long paidOrdersOfSeller(@Param("sellerId") Long sellerId);

    @Select("SELECT COUNT(*) FROM product WHERE seller_id = #{sellerId} AND deleted = 0")
    long countProductsOfSeller(@Param("sellerId") Long sellerId);

    @Select("SELECT COUNT(*) FROM product WHERE seller_id = #{sellerId} AND status = 1 AND deleted = 0")
    long countOnlineProductsOfSeller(@Param("sellerId") Long sellerId);

    @Select("SELECT COUNT(*) FROM trade_order o WHERE o.status = #{status} AND " + SELLER_MATCH)
    long countOrdersOfSeller(@Param("sellerId") Long sellerId, @Param("status") String status);

    @Select("SELECT DATE_FORMAT(IFNULL(o.paid_at, o.created_at), '%Y-%m-%d') AS day, "
            + "COALESCE(SUM(o.total_amount), 0) AS amount, COUNT(*) AS orders FROM trade_order o "
            + "WHERE o.payment_status = 'PAID' AND IFNULL(o.paid_at, o.created_at) >= #{since} AND " + SELLER_MATCH
            + " GROUP BY day ORDER BY day")
    List<DailyRow> salesTrendOfSeller(@Param("sellerId") Long sellerId, @Param("since") LocalDateTime since);

    @Select("SELECT DATE_FORMAT(r.created_at, '%Y-%m-%d') AS day, COALESCE(SUM(r.amount), 0) AS amount, "
            + "COUNT(*) AS orders FROM refund_record r WHERE r.status = 'SUCCESS' AND r.created_at >= #{since} "
            + "AND r.seller_id = #{sellerId} GROUP BY day ORDER BY day")
    List<DailyRow> refundTrendOfSeller(@Param("sellerId") Long sellerId, @Param("since") LocalDateTime since);

    @Select("SELECT DATE_FORMAT(IFNULL(o.paid_at, o.created_at), '%Y-%m-%d') AS day, "
            + "COALESCE(SUM(o.total_amount), 0) AS amount, COUNT(*) AS orders FROM trade_order o "
            + "WHERE o.payment_status = 'PAID' AND IFNULL(o.paid_at, o.created_at) >= #{since} "
            + "GROUP BY day ORDER BY day")
    List<DailyRow> salesTrend(@Param("since") LocalDateTime since);

    @Select("SELECT DATE_FORMAT(r.created_at, '%Y-%m-%d') AS day, COALESCE(SUM(r.amount), 0) AS amount, "
            + "COUNT(*) AS orders FROM refund_record r WHERE r.status = 'SUCCESS' AND r.created_at >= #{since} "
            + "GROUP BY day ORDER BY day")
    List<DailyRow> refundTrend(@Param("since") LocalDateTime since);

    @Select("SELECT oi.product_id AS productId, oi.product_name AS productName, "
            + "SUM(oi.quantity) AS quantity, COALESCE(SUM(oi.amount), 0) AS amount "
            + "FROM order_item oi JOIN trade_order o ON o.id = oi.order_id JOIN product p ON p.id = oi.product_id "
            + "WHERE o.payment_status = 'PAID' AND p.seller_id = #{sellerId} "
            + "GROUP BY oi.product_id, oi.product_name ORDER BY amount DESC LIMIT #{limit}")
    List<ProductSalesRow> topProductsOfSeller(@Param("sellerId") Long sellerId, @Param("limit") int limit);

    /** 单商家订单的唯一商家；跨商家订单返回 null（本项目不允许跨商家下单）。 */
    @Select("SELECT p.seller_id FROM order_item oi JOIN product p ON p.id = oi.product_id "
            + "WHERE oi.order_id = #{orderId} GROUP BY p.seller_id LIMIT 1")
    Long sellerIdOfOrder(@Param("orderId") Long orderId);

    @Data
    class DailyRow {
        private String day;
        private BigDecimal amount;
        private Long orders;
    }

    @Data
    class ProductSalesRow {
        private Long productId;
        private String productName;
        private Long quantity;
        private BigDecimal amount;
    }
}

package com.example.mall.mapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.TradeOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import lombok.Data;
import java.util.List;
import java.time.LocalDateTime;
@Mapper public interface TradeOrderMapper extends BaseMapper<TradeOrder> {
    @Select("SELECT COUNT(*) FROM trade_order")
    long countAll();

    /** 订单页签计数：一条 GROUP BY 拿到各状态单量，不再为了显示角标把全部订单下发。 */
    @Select("SELECT status, COUNT(*) AS total FROM trade_order WHERE user_id = #{userId} GROUP BY status")
    List<StatusCount> countByStatus(@Param("userId") Long userId);

    @Data
    class StatusCount {
        private String status;
        private Long total;
    }

    /** 实收金额：只算支付成功的订单，退款由 AfterSaleMapper 单独扣减。 */
    @Select("SELECT COALESCE(SUM(total_amount), 0) FROM trade_order WHERE payment_status = 'PAID'")
    java.math.BigDecimal sumPaidAmount();

    @Select("SELECT COUNT(*) FROM trade_order WHERE payment_status = 'PAID'")
    long countPaid();

    @Select("SELECT * FROM trade_order WHERE created_at >= #{since} ORDER BY id DESC LIMIT 100")
    List<TradeOrder> selectRecent(@Param("since") LocalDateTime since);
    @Select("SELECT DISTINCT o.* FROM trade_order o JOIN order_item oi ON oi.order_id = o.id JOIN product p ON p.id = oi.product_id WHERE p.seller_id = #{sellerId} ORDER BY o.id DESC")
    List<TradeOrder> selectBySeller(@Param("sellerId") Long sellerId);
    @Update("UPDATE trade_order o SET o.status = 'SHIPPED' WHERE o.id = #{orderId} AND o.status = 'PAID' AND EXISTS (SELECT 1 FROM order_item oi JOIN product p ON p.id = oi.product_id WHERE oi.order_id = o.id AND p.seller_id = #{sellerId})")
    int shipBySeller(@Param("sellerId") Long sellerId, @Param("orderId") Long orderId);
    @Update("UPDATE trade_order SET status = 'PAID', payment_status = 'PAID', paid_at = #{paidAt} WHERE id = #{orderId} AND status = 'PENDING_PAYMENT' AND payment_status = 'UNPAID'")
    int payIfPending(@Param("orderId") Long orderId, @Param("paidAt") LocalDateTime paidAt);
    @Update("UPDATE trade_order SET status = 'CANCELLED' WHERE id = #{orderId} AND status = 'PENDING_PAYMENT'")
    int cancelIfPending(@Param("orderId") Long orderId);

    /** 确认收货同样用状态条件更新：并发的两次确认只有一次成功，也不会把整行旧快照写回去。 */
    @Update("UPDATE trade_order SET status = 'COMPLETED', completed_at = #{completedAt} "
            + "WHERE id = #{orderId} AND status = 'SHIPPED'")
    int completeIfShipped(@Param("orderId") Long orderId, @Param("completedAt") LocalDateTime completedAt);

    /**
     * 退款回写：累加已退金额并按总额判定全额/部分，上限取应付金额。
     * 只由退款流水写入成功后调用一次，因此不需要额外的去重列。
     */
    @Update("UPDATE trade_order SET "
            + "refunded_amount = LEAST(refunded_amount + #{amount}, total_amount), "
            + "refund_status = IF(LEAST(refunded_amount + #{amount}, total_amount) >= total_amount, 'FULL', 'PARTIAL'), "
            + "updated_at = NOW() WHERE id = #{orderId}")
    int applyRefund(@Param("orderId") Long orderId, @Param("amount") java.math.BigDecimal amount);
    @Select("SELECT COUNT(*) FROM trade_order o WHERE o.id = #{orderId} AND EXISTS (SELECT 1 FROM order_item oi JOIN product p ON p.id = oi.product_id WHERE oi.order_id = o.id AND p.seller_id = #{sellerId}) AND NOT EXISTS (SELECT 1 FROM order_item oi JOIN product p ON p.id = oi.product_id WHERE oi.order_id = o.id AND p.seller_id <> #{sellerId})")
    int ownedExclusivelyBySeller(@Param("sellerId") Long sellerId, @Param("orderId") Long orderId);
}

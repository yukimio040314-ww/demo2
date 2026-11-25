package com.example.mall.mapper;

import com.example.mall.vo.LogisticsView;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface LogisticsMapper {
    /**
     * 发货：写入承运商、运单号与发货时间。
     * 历史订单可能在下单时留过 PENDING 行，这里靠唯一键转成已发货，不会出现两条记录。
     */
    @Insert("INSERT INTO order_logistics (order_no, order_id, user_id, status, carrier, tracking_no, shipped_at) "
            + "VALUES (#{orderNo}, #{orderId}, #{userId}, 'SHIPPED', #{carrier}, #{trackingNo}, NOW()) "
            + "ON DUPLICATE KEY UPDATE status = 'SHIPPED', carrier = VALUES(carrier), "
            + "tracking_no = VALUES(tracking_no), shipped_at = NOW()")
    int upsertShipped(@Param("orderNo") String orderNo, @Param("orderId") Long orderId,
                      @Param("userId") Long userId, @Param("carrier") String carrier,
                      @Param("trackingNo") String trackingNo);

    /** 确认收货：已发货才转已签收，重复确认不会改动已签收状态。 */
    @Update("UPDATE order_logistics SET status = 'DELIVERED' WHERE order_id = #{orderId} AND status = 'SHIPPED'")
    int markDelivered(@Param("orderId") Long orderId);

    @Select("SELECT order_no, carrier, tracking_no, status, shipped_at FROM order_logistics WHERE order_id = #{orderId}")
    LogisticsView findByOrderId(@Param("orderId") Long orderId);

    /** 列表页批量取单号，避免每行查一次。 */
    @Select("<script>SELECT order_id, tracking_no FROM order_logistics WHERE order_id IN "
            + "<foreach item='id' collection='orderIds' open='(' separator=',' close=')'>#{id}</foreach></script>")
    List<TrackingNo> findTrackingNos(@Param("orderIds") List<Long> orderIds);

    record TrackingNo(Long orderId, String trackingNo) { }
}

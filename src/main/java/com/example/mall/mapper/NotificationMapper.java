package com.example.mall.mapper;

import com.example.mall.entity.OrderNotification;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface NotificationMapper {
    /** （订单号, 类型）唯一：同一个事件重复投递只留一条。 */
    @Insert("INSERT IGNORE INTO order_notification (order_no, user_id, type, content, status) "
            + "VALUES (#{orderNo}, #{userId}, #{type}, #{content}, 'PENDING')")
    int create(@Param("orderNo") String orderNo, @Param("userId") Long userId,
               @Param("type") String type, @Param("content") String content);

    @Select("SELECT * FROM order_notification WHERE user_id = #{userId} ORDER BY id DESC LIMIT #{limit}")
    List<OrderNotification> list(@Param("userId") Long userId, @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM order_notification WHERE user_id = #{userId} AND status = 'PENDING'")
    long unreadCount(@Param("userId") Long userId);

    @Update("UPDATE order_notification SET status = 'READ' WHERE id = #{id} AND user_id = #{userId}")
    int markRead(@Param("id") Long id, @Param("userId") Long userId);

    @Update("UPDATE order_notification SET status = 'READ' WHERE user_id = #{userId} AND status = 'PENDING'")
    int markAllRead(@Param("userId") Long userId);
}

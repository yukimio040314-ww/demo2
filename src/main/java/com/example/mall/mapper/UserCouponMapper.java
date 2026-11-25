package com.example.mall.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.UserCoupon;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

@Mapper
public interface UserCouponMapper extends BaseMapper<UserCoupon> {

    /**
     * 锁定券：条件更新保证同一张券并发下单只成功一笔。
     * 条件里带上 user_id 防止使用他人券，带上 expire_at 防止过期券锁定。
     */
    @Update("UPDATE user_coupon SET status = 'LOCKED', order_id = #{orderId}, order_no = #{orderNo} "
            + "WHERE id = #{userCouponId} AND user_id = #{userId} AND status = 'AVAILABLE' AND expire_at >= NOW()")
    int lock(@Param("userCouponId") Long userCouponId, @Param("userId") Long userId,
             @Param("orderId") Long orderId, @Param("orderNo") String orderNo);

    /** 释放：取消/超时关单时把券退回可用；已过有效期的直接转 EXPIRED，且不延长有效期。 */
    @Update("UPDATE user_coupon SET status = IF(expire_at < NOW(), 'EXPIRED', 'AVAILABLE'), order_id = NULL, order_no = NULL "
            + "WHERE order_id = #{orderId} AND status = 'LOCKED'")
    int releaseByOrder(@Param("orderId") Long orderId);

    /** 核销：支付成功后 LOCKED → USED。 */
    @Update("UPDATE user_coupon SET status = 'USED', used_at = #{usedAt} WHERE order_id = #{orderId} AND status = 'LOCKED'")
    int useByOrder(@Param("orderId") Long orderId, @Param("usedAt") LocalDateTime usedAt);

    /** 把已到期但仍为 AVAILABLE 的券标记为 EXPIRED，供定时任务与列表展示使用。 */
    @Update("UPDATE user_coupon SET status = 'EXPIRED' WHERE status = 'AVAILABLE' AND expire_at < NOW()")
    int expireOverdue();
}

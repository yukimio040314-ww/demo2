package com.example.mall.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.Coupon;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface CouponMapper extends BaseMapper<Coupon> {

    /**
     * 原子占位：库存、时间窗、上架状态全部作为条件，避免超发。
     * 返回 0 表示已领完 / 已过期 / 已停用。
     */
    @Update("UPDATE coupon SET claimed_quantity = claimed_quantity + 1 "
            + "WHERE id = #{couponId} AND status = 1 AND claimed_quantity < total_quantity "
            + "AND start_at <= NOW() AND end_at >= NOW()")
    int claimSlot(@Param("couponId") Long couponId);

    /**
     * 软删除：已被领取过的券只能隐藏，不能物理删除，否则用户手里的券与历史订单会失去模板信息。
     * 条件带 deleted_at IS NULL，保证并发重复删除只有一次生效。
     */
    @Update("UPDATE coupon SET deleted_at = NOW(), updated_at = NOW() WHERE id = #{couponId} AND deleted_at IS NULL")
    int softDelete(@Param("couponId") Long couponId);
}

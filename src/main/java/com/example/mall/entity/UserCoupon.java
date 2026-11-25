package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户持有的券。状态机：AVAILABLE（可提）→ LOCKED（已锁定订单）→ USED（已核销）；
 * 未支付取消可从 LOCKED 回到 AVAILABLE，恢复时若已过有效期则转 EXPIRED。
 */
@Data
@TableName("user_coupon")
public class UserCoupon {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long couponId;
    private Long userId;
    private Integer claimSeq;
    private String status;
    private Long orderId;
    private String orderNo;
    private LocalDateTime receivedAt;
    private LocalDateTime usedAt;
    private LocalDateTime expireAt;
}

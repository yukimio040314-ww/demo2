package com.example.mall.vo;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 我的券：券模板信息 + 持有状态。 */
public record UserCouponView(Long id, Long couponId, Long sellerId, String name, BigDecimal thresholdAmount,
                             BigDecimal discountAmount, String status, LocalDateTime expireAt,
                             String orderNo, LocalDateTime usedAt) {
}

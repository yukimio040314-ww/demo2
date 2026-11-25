package com.example.mall.vo;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 领券中心列表项：包含发放信息与"我能否领取"的原因。 */
public record CouponVo(Long id, Long sellerId, String name, BigDecimal thresholdAmount, BigDecimal discountAmount,
                       int totalQuantity, int claimedQuantity, int remaining, int perUserLimit,
                       LocalDateTime startAt, LocalDateTime endAt, boolean onSale,
                       int claimedByMe, boolean claimable, String reason) {
}

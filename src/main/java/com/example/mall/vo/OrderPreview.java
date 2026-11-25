package com.example.mall.vo;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 结算试算结果。金额一律由服务端按商品快照计算，前端只做展示。
 *
 * @param originalAmount 商品原价合计 G
 * @param discountAmount 券优惠 D（未选券时为 0）
 * @param payableAmount  应付 P = G − D
 * @param bestUserCouponId 优惠最大的可用券，便于前端默认选中
 * @param coupons        当前用户持有的券及其可用性与原因
 */
public record OrderPreview(BigDecimal originalAmount, BigDecimal discountAmount, BigDecimal payableAmount,
                           Long bestUserCouponId, List<Option> coupons) {

    public record Option(Long userCouponId, String name, BigDecimal thresholdAmount, BigDecimal discountAmount,
                         boolean usable, String reason, LocalDateTime expireAt) {
    }
}

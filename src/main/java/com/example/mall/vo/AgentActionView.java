package com.example.mall.vo;

import java.math.BigDecimal;
import java.util.List;

/**
 * 待用户确认的写操作。Agent 只能生成草稿，真正执行必须由用户在前端确认。
 *
 * <p>{@code type} 取值决定前端渲染哪种卡片：{@code ADD_TO_CART} 只填商品与数量，
 * {@code PLACE_ORDER} 额外带 {@link Checkout}，用于一次性展示地址、商品行、优惠与应付。
 * 金额、地址、券均由服务端在生成草稿时快照，前端只做展示。</p>
 */
public record AgentActionView(String token, String type, Long productId, String productName,
                              int quantity, BigDecimal amount, String hint, Checkout checkout) {

    /** 加购卡片只有商品维度，保留原构造签名，避免调用方为零值字段赋值。 */
    public AgentActionView(String token, String type, Long productId, String productName,
                           int quantity, BigDecimal amount, String hint) {
        this(token, type, productId, productName, quantity, amount, hint, null);
    }

    /**
     * @param items          订单商品行，价格与数量为生成草稿时的快照
     * @param addressText    完整收货地址，前端直接展示，不再拼接
     * @param originalAmount 商品原价合计
     * @param discountAmount 券优惠，未用券时为 0
     * @param payableAmount  应付金额
     * @param payHint        支付说明，用于区分"演示支付可用"与"需到订单页支付"
     */
    public record Checkout(List<Line> items, Long addressId, String receiver, String phone, String addressText,
                           BigDecimal originalAmount, BigDecimal discountAmount, BigDecimal payableAmount,
                           String couponName, boolean payNow, String payHint) {
    }

    public record Line(Long productId, String productName, int quantity, BigDecimal price, BigDecimal amount) {
    }
}

package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("trade_order")
public class TradeOrder {
    @TableId(type = IdType.AUTO) private Long id;
    private String orderNo;
    private String requestNo;
    private Long userId;
    private Long addressId;
    /** 优惠前商品金额（券门槛按它计算） */
    private BigDecimal originalAmount;
    /** 券优惠金额 */
    private BigDecimal discountAmount;
    /** 使用的用户券 ID 与券名称快照 */
    private Long userCouponId;
    private String couponName;
    /** 应付金额 = originalAmount − discountAmount，支付回调按它校验 */
    private BigDecimal totalAmount;
    private String status;
    private String paymentStatus;
    /** NONE 无退款 / PARTIAL 部分退款 / FULL 全额退款，由退款流水累加而来 */
    private String refundStatus;
    /** 已退款金额：多次退款累加，不超过应付金额 */
    private BigDecimal refundedAmount;
    private String remark;
    private LocalDateTime createdAt;
    private LocalDateTime paidAt;
    private LocalDateTime completedAt;
    private LocalDateTime updatedAt;
    /** 运单号：由商家/管理端列表按需批量回填，不落在订单表 */
    @TableField(exist = false) private String trackingNo;
}

package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 退款流水：售后审核通过时产生，经营分析的退款口径只读这张表。 */
@Data
@TableName("refund_record")
public class RefundRecord {
    @TableId(type = IdType.AUTO) private Long id;
    private String refundNo;
    private String afterSaleNo;
    private Long orderId;
    private String orderNo;
    private Long userId;
    private Long sellerId;
    private String type;
    private BigDecimal amount;
    private String status;
    private String channel;
    private LocalDateTime createdAt;
}

package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 电子发票：金额取订单实付快照，一单一票（order_id 唯一）。 */
@Data
@TableName("invoice")
public class Invoice {
    @TableId(type = IdType.AUTO) private Long id;
    private Long orderId;
    private String orderNo;
    private Long userId;
    /** 1 个人 2 企业 */
    private Integer type;
    private String title;
    private String taxNo;
    private BigDecimal amount;
    private String email;
    /** APPLIED / ISSUED / REJECTED / VOIDED */
    private String status;
    private String invoiceNo;
    private LocalDateTime issuedAt;
    private String rejectReason;
    private String voidReason;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

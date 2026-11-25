package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("after_sale")
public class AfterSale {
    @TableId(type = IdType.AUTO) private Long id;
    private String afterSaleNo;
    private Long orderId;
    private Long userId;
    private String type;
    private String reason;
    private BigDecimal amount;
    private String status;
    private String auditRemark;
    /** 关联的退款流水单号：审核通过后由售后列表回填，换货或未通过为空。 */
    @TableField(exist = false) private String refundNo;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

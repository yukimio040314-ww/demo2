package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("payment_record")
public class PaymentRecord {
    @TableId(type = IdType.AUTO) private Long id;
    private String orderNo;
    private String paymentNo;
    private BigDecimal amount;
    private String status;
    private LocalDateTime paidAt;
    /** 最近一次回调处理时间。 */
    private LocalDateTime callbackAt;
    /** 回调累计到达次数（含失败），用于识别异常高频重放。 */
    private Integer callbackCount;
    /** 最近一次失败原因；成功时显式置空。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS) private String failReason;
    /** 签名原文快照，仅含业务字段，不含密钥。 */
    private String rawPayload;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

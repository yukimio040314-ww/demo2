package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 店铺入驻申请：一个用户一条，被拒后重新申请复用同一条记录。 */
@Data
@TableName("shop")
public class Shop {
    @TableId(type = IdType.AUTO) private Long id;
    private Long sellerId;
    private String name;
    private String description;
    /** PENDING 待审核 / ACTIVE 已开通 / REJECTED 已拒绝 */
    private String status;
    private String auditRemark;
    private Long auditedBy;
    private LocalDateTime auditedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

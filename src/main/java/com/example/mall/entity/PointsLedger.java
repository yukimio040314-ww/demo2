package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 积分流水：一笔订单一条，order_no 唯一键保证支付回调重复投递不会重复发放。 */
@Data
@TableName("points_ledger")
public class PointsLedger {
    @TableId(type = IdType.AUTO) private Long id;
    private Long userId;
    private String orderNo;
    private Integer points;
    private LocalDateTime createdAt;
}

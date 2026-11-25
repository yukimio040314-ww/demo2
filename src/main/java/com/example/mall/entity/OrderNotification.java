package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 站内消息：按（订单号, 类型）唯一，同一事件的重复投递不会产生第二条。 */
@Data
@TableName("order_notification")
public class OrderNotification {
    @TableId(type = IdType.AUTO) private Long id;
    private String orderNo;
    private Long userId;
    private String type;
    private String content;
    private String status;
    private LocalDateTime createdAt;
}

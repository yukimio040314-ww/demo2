package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 商品评价：一订单明细一条首评，order_item_id 唯一键防重复提交。 */
@Data
@TableName("product_review")
public class ProductReview {
    @TableId(type = IdType.AUTO) private Long id;
    private Long orderId;
    private Long orderItemId;
    private Long productId;
    private Long userId;
    private Long sellerId;
    private Integer rating;
    private String content;
    private Integer anonymous;
    private String status;
    private String hideReason;
    private String replyContent;
    private LocalDateTime replyAt;
    private String appendContent;
    private LocalDateTime appendAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

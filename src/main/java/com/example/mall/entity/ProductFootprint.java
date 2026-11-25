package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("product_footprint")
public class ProductFootprint {
    @TableId(type = IdType.AUTO) private Long id;
    private Long userId;
    private Long productId;
    private Integer viewCount;
    private LocalDateTime lastViewedAt;
}

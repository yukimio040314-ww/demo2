package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 商品结构化参数：一行一个参数，便于按参数名横向对齐做对比。 */
@Data
@TableName("product_spec")
public class ProductSpec {
    @TableId(type = IdType.AUTO) private Long id;
    private Long productId;
    private String specKey;
    private String specValue;
    private String unit;
    /** HIGHER_BETTER / LOWER_BETTER / NONE（NONE 表示仅展示、不判优） */
    private String compareDirection;
    private Integer sortNo;
    private LocalDateTime createdAt;
}

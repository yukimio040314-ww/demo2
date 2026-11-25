package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 商品库存：下单事务唯一操作对象，product.stock 只是它的读模型。 */
@Data
@TableName("product_stock")
public class ProductStock {
    @TableId(type = IdType.INPUT) private Long productId;
    private Integer stock;
    private Integer sales;
    private Integer version;
    private LocalDateTime updatedAt;
}

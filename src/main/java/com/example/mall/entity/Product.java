package com.example.mall.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("product")
public class Product {
    @TableId(type = IdType.AUTO) private Long id;
    private Long sellerId;
    private Long categoryId;
    private String name;
    private String brand;
    private String description;
    private String mainImage;
    private BigDecimal price;
    private Integer stock;
    private Integer sales;
    private Integer version;
    private Integer status;
    /**
     * 软删除标记。商品被删后行仍保留，历史订单与经营分析仍能 JOIN 到它；
     * BaseMapper 的查询会自动排除 deleted=1，原生 SQL 需自行加条件。
     */
    @TableLogic private Integer deleted;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    /* 口碑统计不落库：由 ReviewService 按可见评价实时聚合后填充，避免冗余字段与真实数据不一致 */
    @TableField(exist = false) private java.math.BigDecimal rating;
    @TableField(exist = false) private Long reviewCount;
}

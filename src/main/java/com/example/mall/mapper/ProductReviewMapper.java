package com.example.mall.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.ProductReview;
import lombok.Data;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;

@Mapper
public interface ProductReviewMapper extends BaseMapper<ProductReview> {

    /** 批量取商品口碑，避免列表页逐个商品查一次（N+1）。只统计可见评价。 */
    @Select("<script>SELECT product_id AS productId, AVG(rating) AS average, COUNT(*) AS total "
            + "FROM product_review WHERE status = 'VISIBLE' AND product_id IN "
            + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach> "
            + "GROUP BY product_id</script>")
    List<ProductRating> ratingOf(@Param("ids") List<Long> ids);

    @Select("SELECT rating, COUNT(*) AS total FROM product_review "
            + "WHERE product_id = #{productId} AND status = 'VISIBLE' GROUP BY rating")
    List<RatingCount> countByRating(@Param("productId") Long productId);

    @Data
    class ProductRating {
        private Long productId;
        private BigDecimal average;
        private Long total;
    }

    @Data
    class RatingCount {
        private Integer rating;
        private Long total;
    }
}

package com.example.mall.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.ProductFootprint;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ProductFootprintMapper extends BaseMapper<ProductFootprint> {
    /** 同一商品只保留一条投影，重复浏览累加次数并刷新时间。 */
    @Insert("INSERT INTO product_footprint(user_id, product_id) VALUES(#{userId}, #{productId}) "
            + "ON DUPLICATE KEY UPDATE view_count = view_count + 1, last_viewed_at = CURRENT_TIMESTAMP")
    int touch(@Param("userId") Long userId, @Param("productId") Long productId);

    /** 超出上限时删掉最旧的，避免足迹表随时间无限增长。 */
    @Delete("DELETE FROM product_footprint WHERE user_id = #{userId} AND id NOT IN ("
            + "SELECT id FROM (SELECT id FROM product_footprint WHERE user_id = #{userId} "
            + "ORDER BY last_viewed_at DESC, id DESC LIMIT #{keep}) kept)")
    int trim(@Param("userId") Long userId, @Param("keep") int keep);
}

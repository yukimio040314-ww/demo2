package com.example.mall.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.ProductFavorite;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ProductFavoriteMapper extends BaseMapper<ProductFavorite> {
    /** 重复收藏命中唯一键时不做任何修改，保证并发下也只留一行。 */
    @Insert("INSERT INTO product_favorite(user_id, product_id) VALUES(#{userId}, #{productId}) "
            + "ON DUPLICATE KEY UPDATE id = id")
    int addIfAbsent(@Param("userId") Long userId, @Param("productId") Long productId);

    @Select("SELECT COUNT(*) FROM product_favorite WHERE user_id = #{userId} AND product_id = #{productId}")
    int countOwned(@Param("userId") Long userId, @Param("productId") Long productId);
}

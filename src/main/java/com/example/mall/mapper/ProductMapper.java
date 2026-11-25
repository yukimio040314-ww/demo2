package com.example.mall.mapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.Product;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper public interface ProductMapper extends BaseMapper<Product> {
    @Select("SELECT COUNT(*) FROM product WHERE deleted = 0")
    long countAll();

    /** 自然语言搜索的在售品牌词典：只取去重后的品牌列，不为几个品牌拉回整张商品表。 */
    @Select("SELECT DISTINCT brand FROM product WHERE status = 1 AND deleted = 0")
    List<String> listActiveBrands();

    /** 把 product_stock 的值投影到商品表；product.stock/sales 不再由业务直接写入。 */
    @Update("UPDATE product p JOIN product_stock s ON s.product_id = p.id "
            + "SET p.stock = s.stock, p.sales = s.sales WHERE p.id = #{productId}")
    int syncStockFromInventory(@Param("productId") Long productId);

    @Update("UPDATE product p JOIN product_stock s ON s.product_id = p.id JOIN order_item oi ON oi.product_id = p.id "
            + "SET p.stock = s.stock, p.sales = s.sales WHERE oi.order_id = #{orderId}")
    int syncStockByOrder(@Param("orderId") Long orderId);
}

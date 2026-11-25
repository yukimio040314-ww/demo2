package com.example.mall.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.ProductStock;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ProductStockMapper extends BaseMapper<ProductStock> {

    /** 条件扣减：库存不足时返回 0，由调用方给文案；不做先查后扣，避免 TOCTOU。 */
    @Update("UPDATE product_stock SET stock = stock - #{quantity}, version = version + 1 "
            + "WHERE product_id = #{productId} AND stock >= #{quantity}")
    int deduct(@Param("productId") Long productId, @Param("quantity") int quantity);

    @Update("UPDATE product_stock SET stock = stock + #{quantity}, version = version + 1 "
            + "WHERE product_id = #{productId}")
    int replenish(@Param("productId") Long productId, @Param("quantity") int quantity);

    /** 扣减失败后读当前值给提示；加锁读才能看到其它事务刚提交的结果，否则读到事务快照里的旧值。 */
    @Select("SELECT stock FROM product_stock WHERE product_id = #{productId} FOR UPDATE")
    Integer lockStock(@Param("productId") Long productId);

    /** 卖家设置绝对库存；销量由支付流程维护，这里不覆盖。 */
    @Insert("INSERT INTO product_stock (product_id, stock, sales) VALUES (#{productId}, #{stock}, 0) "
            + "ON DUPLICATE KEY UPDATE stock = #{stock}, version = version + 1")
    int upsertStock(@Param("productId") Long productId, @Param("stock") int stock);

    /** 支付成功累加销量：库存表与订单明细此时同库，一条语句完成；拆库后改为订单侧发事件。 */
    @Update("UPDATE product_stock s JOIN order_item oi ON oi.product_id = s.product_id "
            + "SET s.sales = s.sales + oi.quantity, s.version = s.version + 1 WHERE oi.order_id = #{orderId}")
    int addSalesByOrder(@Param("orderId") Long orderId);

    @Select("SELECT DISTINCT product_id FROM order_item WHERE order_id = #{orderId}")
    List<Long> productIdsOfOrder(@Param("orderId") Long orderId);
}

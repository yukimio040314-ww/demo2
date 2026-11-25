package com.example.mall.mapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.AfterSale;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Select;
import java.util.List;
@Mapper public interface AfterSaleMapper extends BaseMapper<AfterSale> {
    @Update("UPDATE after_sale SET status = #{status}, audit_remark = #{remark}, updated_at = NOW() WHERE id = #{id} AND status = 'PENDING_REVIEW'")
    int auditIfPending(@Param("id") Long id, @Param("status") String status, @Param("remark") String remark);
    @Select("SELECT DISTINCT a.* FROM after_sale a JOIN order_item oi ON oi.order_id = a.order_id JOIN product p ON p.id = oi.product_id WHERE p.seller_id = #{sellerId} AND NOT EXISTS (SELECT 1 FROM order_item oi2 JOIN product p2 ON p2.id = oi2.product_id WHERE oi2.order_id = a.order_id AND p2.seller_id <> #{sellerId}) ORDER BY a.id DESC")
    List<AfterSale> selectBySeller(@Param("sellerId") Long sellerId);
}

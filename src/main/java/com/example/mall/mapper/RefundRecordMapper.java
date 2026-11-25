package com.example.mall.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.RefundRecord;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;

@Mapper
public interface RefundRecordMapper extends BaseMapper<RefundRecord> {

    /** 售后单号唯一键兜底：重复审核不会产生第二笔退款流水。 */
    @Insert("INSERT IGNORE INTO refund_record "
            + "(refund_no, after_sale_no, order_id, order_no, user_id, seller_id, type, amount, status, channel) "
            + "VALUES (#{refundNo}, #{afterSaleNo}, #{orderId}, #{orderNo}, #{userId}, #{sellerId}, #{type}, #{amount}, 'SUCCESS', 'MOCK')")
    int insertIgnore(RefundRecord record);

    @Select("SELECT COALESCE(SUM(amount), 0) FROM refund_record WHERE status = 'SUCCESS'")
    BigDecimal sumAll();

    @Select("SELECT COUNT(*) FROM refund_record WHERE status = 'SUCCESS'")
    long countAll();

    @Select("SELECT COALESCE(SUM(amount), 0) FROM refund_record WHERE status = 'SUCCESS' AND seller_id = #{sellerId}")
    BigDecimal sumBySeller(@Param("sellerId") Long sellerId);

    @Select("SELECT COUNT(*) FROM refund_record WHERE status = 'SUCCESS' AND seller_id = #{sellerId}")
    long countBySeller(@Param("sellerId") Long sellerId);

    @Select("SELECT * FROM refund_record WHERE order_id = #{orderId} ORDER BY id DESC")
    List<RefundRecord> listByOrder(@Param("orderId") Long orderId);

    @Select("SELECT * FROM refund_record WHERE after_sale_no = #{afterSaleNo}")
    RefundRecord findByAfterSaleNo(@Param("afterSaleNo") String afterSaleNo);
}

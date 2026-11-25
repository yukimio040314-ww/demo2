package com.example.mall.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.Shop;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ShopMapper extends BaseMapper<Shop> {
    /** 只有待审核能流转，重复审核返回 0，避免两个管理员同时点通过。 */
    @Update("UPDATE shop SET status = #{status}, audit_remark = #{remark}, audited_by = #{operatorId}, "
            + "audited_at = NOW() WHERE id = #{id} AND status = 'PENDING'")
    int auditIfPending(@Param("id") Long id, @Param("status") String status,
                       @Param("remark") String remark, @Param("operatorId") Long operatorId);

    /** 被拒后重新申请：复用同一条记录，清空上一次审核信息。 */
    @Update("UPDATE shop SET name = #{name}, description = #{description}, status = 'PENDING', "
            + "audit_remark = NULL, audited_by = NULL, audited_at = NULL "
            + "WHERE id = #{id} AND status = 'REJECTED'")
    int reopen(@Param("id") Long id, @Param("name") String name, @Param("description") String description);
}

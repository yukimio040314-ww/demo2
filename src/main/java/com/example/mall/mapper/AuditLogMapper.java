package com.example.mall.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.AuditLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AuditLogMapper extends BaseMapper<AuditLog> {

    /** 单行加锁：保证并发写入时链不会分叉 */
    @Select("SELECT last_hash FROM audit_chain_head WHERE id = 1 FOR UPDATE")
    String lockHead();

    @Update("UPDATE audit_chain_head SET last_hash = #{hash}, last_id = #{id} WHERE id = 1")
    int updateHead(@Param("hash") String hash, @Param("id") Long id);

    @Select("SELECT last_hash FROM audit_chain_head WHERE id = 1")
    String currentHead();
}

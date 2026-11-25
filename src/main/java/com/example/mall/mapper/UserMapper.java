package com.example.mall.mapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.mall.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
@Mapper public interface UserMapper extends BaseMapper<User> {
    /** 管理端统计只取计数，不把用户行读进内存。 */
    @Select("SELECT COUNT(*) FROM sys_user")
    long countAll();

    @Select("SELECT COUNT(*) FROM sys_user WHERE role = #{role}")
    long countByRole(String role);
}

package com.example.mall.mapper;

import com.example.mall.entity.PointsLedger;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface PointsMapper {
    @Insert("INSERT IGNORE INTO points_ledger (user_id, order_no, points) VALUES (#{userId}, #{orderNo}, #{points})")
    int insertLedger(@Param("userId") Long userId, @Param("orderNo") String orderNo, @Param("points") int points);

    @Insert("INSERT INTO user_points_account (user_id, points) VALUES (#{userId}, #{points}) ON DUPLICATE KEY UPDATE points = points + #{points}")
    int increaseBalance(@Param("userId") Long userId, @Param("points") int points);

    /** 没有账户记录时返回 null，由调用方按 0 处理。 */
    @Select("SELECT points FROM user_points_account WHERE user_id = #{userId}")
    Integer balanceOf(@Param("userId") Long userId);

    @Select("SELECT COALESCE(SUM(points), 0) FROM points_ledger WHERE user_id = #{userId}")
    long totalEarned(@Param("userId") Long userId);

    @Select("SELECT * FROM points_ledger WHERE user_id = #{userId} ORDER BY id DESC LIMIT #{limit}")
    List<PointsLedger> recent(@Param("userId") Long userId, @Param("limit") int limit);
}

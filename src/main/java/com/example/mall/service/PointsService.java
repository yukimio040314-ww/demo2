package com.example.mall.service;

import com.example.mall.mapper.PointsMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 积分查询。发放走 {@link OrderSideEffectService#onPaid}（支付成功时），这里只读。
 *
 * <p>余额与流水分开取：余额读账户表（O(1)），累计获得与最近明细读流水表，
 * 两者都由 order_no 唯一键保证一单只发一次。</p>
 */
@Service
public class PointsService {
    private static final int RECENT_LIMIT = 10;

    private final PointsMapper pointsMapper;

    public PointsService(PointsMapper pointsMapper) {
        this.pointsMapper = pointsMapper;
    }

    public record Entry(String orderNo, int points, LocalDateTime createdAt) { }

    public record Summary(int points, long totalEarned, List<Entry> recent) { }

    public Summary of(Long userId) {
        Integer balance = pointsMapper.balanceOf(userId);
        return new Summary(balance == null ? 0 : balance, pointsMapper.totalEarned(userId),
                pointsMapper.recent(userId, RECENT_LIMIT).stream()
                        .map(row -> new Entry(row.getOrderNo(),
                                row.getPoints() == null ? 0 : row.getPoints(), row.getCreatedAt()))
                        .toList());
    }
}

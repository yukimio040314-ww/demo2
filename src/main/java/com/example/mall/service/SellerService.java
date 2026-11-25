package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.mall.common.BusinessException;
import com.example.mall.common.PageResult;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.StatsMapper;
import com.example.mall.mapper.TradeOrderMapper;
import com.example.mall.vo.LogisticsView;
import com.example.mall.vo.SellerDashboard;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SellerService {
    private final StatsMapper statsMapper;
    private final TradeOrderMapper orderMapper;
    private final AuditService auditService;
    private final AnalyticsService analyticsService;
    private final LogisticsService logisticsService;

    public SellerService(StatsMapper statsMapper, TradeOrderMapper orderMapper, AuditService auditService,
                         AnalyticsService analyticsService, LogisticsService logisticsService) {
        this.statsMapper = statsMapper;
        this.orderMapper = orderMapper;
        this.auditService = auditService;
        this.analyticsService = analyticsService;
        this.logisticsService = logisticsService;
    }

    /** 看板全部走聚合，不再把本店商品与订单整表读进内存。 */
    public SellerDashboard dashboard(Long sellerId) {
        return new SellerDashboard(
                statsMapper.countProductsOfSeller(sellerId),
                statsMapper.countOnlineProductsOfSeller(sellerId),
                statsMapper.countOrdersOfSeller(sellerId, "PAID"),
                statsMapper.countOrdersOfSeller(sellerId, "SHIPPED"),
                analyticsService.ofSeller(sellerId));
    }

    /**
     * 本店订单分页。用 EXISTS 判定归属：一单多明细不会重复计数，分页 COUNT 也能正常下推。
     */
    public PageResult<TradeOrder> orders(Long sellerId, int page, int size, String status) {
        LambdaQueryWrapper<TradeOrder> wrapper = new LambdaQueryWrapper<TradeOrder>()
                .exists("SELECT 1 FROM order_item oi JOIN product p ON p.id = oi.product_id "
                        + "WHERE oi.order_id = trade_order.id AND p.seller_id = {0}", sellerId)
                .eq(status != null && !status.isBlank(), TradeOrder::getStatus, status)
                .orderByDesc(TradeOrder::getId);
        PageResult<TradeOrder> result = PageResult.of(orderMapper.selectPage(new Page<>(Math.max(1, page), Math.min(Math.max(1, size), 100)), wrapper));
        logisticsService.fillTrackingNos(result.getRecords());
        return result;
    }
    /** 发货：先做状态条件更新，成功后再登记物流；两者同一事务，不会出现"已发货但没有单号"。 */
    @Transactional
    public LogisticsView ship(Long sellerId, Long orderId, String carrier, String trackingNo) {
        if (orderMapper.shipBySeller(sellerId, orderId) != 1) throw new BusinessException("订单无法发货或不属于当前商家");
        LogisticsView logistics = logisticsService.ship(orderMapper.selectById(orderId), carrier, trackingNo);
        auditService.record("ORDER_SHIP", "ORDER", orderId,
                "carrier=" + (logistics == null ? null : logistics.carrier())
                        + ", trackingNo=" + (logistics == null ? null : logistics.trackingNo()));
        return logistics;
    }
}

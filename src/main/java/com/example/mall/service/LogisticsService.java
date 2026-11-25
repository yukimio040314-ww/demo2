package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.LogisticsMapper;
import com.example.mall.mapper.TradeOrderMapper;
import com.example.mall.vo.LogisticsView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 物流：只在真实节点上写数据（发货、签收），不生成虚假轨迹。
 *
 * <p>演示环境没有快递公司的对接资质，运单号由系统生成并明示为演示单号；
 * 查询接口只返回库里真实存在的节点，未发货时返回 null，前端显示"待发货"。</p>
 */
@Service
public class LogisticsService {
    private static final String DEFAULT_CARRIER = "顺丰速运";

    private final LogisticsMapper logisticsMapper;
    private final TradeOrderMapper orderMapper;

    public LogisticsService(LogisticsMapper logisticsMapper, TradeOrderMapper orderMapper) {
        this.logisticsMapper = logisticsMapper;
        this.orderMapper = orderMapper;
    }

    /** 发货：承运商与运单号都可省略，省略时生成演示单号（单号里带订单号，便于核对）。 */
    @Transactional
    public LogisticsView ship(TradeOrder order, String carrier, String trackingNo) {
        if (order == null) return null;
        String finalCarrier = blank(carrier) ? DEFAULT_CARRIER : carrier.trim();
        String finalNo = blank(trackingNo) ? "SF" + order.getOrderNo() : trackingNo.trim();
        logisticsMapper.upsertShipped(order.getOrderNo(), order.getId(), order.getUserId(), finalCarrier, finalNo);
        return new LogisticsView(order.getOrderNo(), finalCarrier, finalNo, "SHIPPED", LocalDateTime.now());
    }

    @Transactional
    public void deliver(Long orderId) {
        logisticsMapper.markDelivered(orderId);
    }

    /** 只允许订单本人查看；未发货返回 null，由前端按"待发货"展示。 */
    public LogisticsView view(Long userId, Long orderId) {
        TradeOrder order = orderMapper.selectById(orderId);
        if (order == null) throw new BusinessException(404, "订单不存在");
        if (!userId.equals(order.getUserId())) throw new BusinessException(403, "无权访问该订单");
        return logisticsMapper.findByOrderId(orderId);
    }

    /** 列表页批量回填运单号：一次 IN 查询，未发货的订单保持 null。 */
    public void fillTrackingNos(List<TradeOrder> orders) {
        if (orders == null || orders.isEmpty()) return;
        Map<Long, String> trackingNos = logisticsMapper.findTrackingNos(orders.stream().map(TradeOrder::getId).toList())
                .stream().collect(Collectors.toMap(LogisticsMapper.TrackingNo::orderId,
                        row -> row.trackingNo() == null ? "" : row.trackingNo(), (existing, duplicate) -> existing));
        for (TradeOrder order : orders) {
            String trackingNo = trackingNos.get(order.getId());
            order.setTrackingNo(trackingNo == null || trackingNo.isEmpty() ? null : trackingNo);
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}

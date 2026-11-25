package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.mall.common.BusinessException;
import com.example.mall.common.PageResult;
import com.example.mall.dto.TradeRequests;
import com.example.mall.entity.CartItem;
import com.example.mall.entity.OrderItem;
import com.example.mall.entity.Product;
import com.example.mall.entity.TradeOrder;
import com.example.mall.entity.UserAddress;
import com.example.mall.mapper.CartItemMapper;
import com.example.mall.mapper.OrderItemMapper;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.TradeOrderMapper;
import com.example.mall.mapper.UserAddressMapper;
import com.example.mall.vo.OrderPreview;
import com.example.mall.vo.OrderView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.example.mall.mq.OrderCreateCommand;
import org.springframework.beans.factory.ObjectProvider;

@Service
public class OrderService {
    private static final Logger log = LoggerFactory.getLogger(OrderService.class);
    private final TradeOrderMapper orderMapper;
    private final OrderItemMapper itemMapper;
    private final ProductMapper productMapper;
    private final CartItemMapper cartMapper;
    private final UserAddressMapper addressMapper;
    private final StockService stockService;
    private final OrderTransactionalService transactionalService;
    private final OrderTransactionPublisher transactionPublisher;
    private final CouponService couponService;
    private final OrderSideEffectService sideEffectService;
    private final LogisticsService logisticsService;
    public OrderService(TradeOrderMapper orderMapper, OrderItemMapper itemMapper, ProductMapper productMapper, com.example.mall.mapper.CartItemMapper cartMapper, UserAddressMapper addressMapper, StockService stockService, OrderTransactionalService transactionalService, ObjectProvider<OrderTransactionPublisher> transactionPublisher, CouponService couponService, OrderSideEffectService sideEffectService, LogisticsService logisticsService) { this.orderMapper = orderMapper; this.itemMapper = itemMapper; this.productMapper = productMapper; this.cartMapper = cartMapper; this.addressMapper = addressMapper; this.stockService = stockService; this.transactionalService = transactionalService; this.transactionPublisher = transactionPublisher.getIfAvailable(); this.couponService = couponService; this.sideEffectService = sideEffectService; this.logisticsService = logisticsService; }

    public TradeOrder create(Long userId, TradeRequests.OrderCreate request) {
        OrderCreateCommand command = new OrderCreateCommand(request.requestNo(), userId, request.addressId(), request.remark(),
                request.userCouponId(), List.of(new OrderCreateCommand.Item(request.productId(), request.quantity(), null)));
        return executeCreate(command);
    }

    public TradeOrder createFromCart(Long userId, TradeRequests.CartOrderCreate request) {
        List<CartItem> cartItems = cartMapper.selectList(new LambdaQueryWrapper<CartItem>().eq(CartItem::getUserId, userId).eq(CartItem::getSelected, 1));
        if (cartItems.isEmpty()) throw new BusinessException("请先选择要结算的商品");
        List<OrderCreateCommand.Item> items = cartItems.stream()
                .map(item -> new OrderCreateCommand.Item(item.getProductId(), item.getQuantity(), item.getId())).toList();
        return executeCreate(new OrderCreateCommand(request.requestNo(), userId, request.addressId(), request.remark(), request.userCouponId(), items));
    }

    /**
     * 按服务端快照下单：商品行由调用方在生成草稿时锁定（含 cartItemId），
     * 确认阶段重复校验由事务服务重做，这里只负责组命令和转发，避免复制库存与券逻辑。
     */
    public TradeOrder createFromItems(Long userId, String requestNo, Long addressId, String remark,
                                      Long userCouponId, List<OrderCreateCommand.Item> items) {
        if (requestNo == null || requestNo.isBlank() || requestNo.length() > 64) throw new BusinessException("下单请求号无效");
        if (addressId == null) throw new BusinessException("请选择收货地址");
        if (items == null || items.isEmpty()) throw new BusinessException("请先选择要结算的商品");
        return executeCreate(new OrderCreateCommand(requestNo, userId, addressId, remark, userCouponId, items));
    }

    private TradeOrder executeCreate(OrderCreateCommand command) {
        TradeOrder order = transactionPublisher == null ? transactionalService.create(command) : transactionPublisher.send(command);
        notifyCreated(order);
        return order;
    }

    /** 下单消息：MQ 开启时由消费者写（唯一键幂等），关闭时在这里补，保证两种模式都能看到消息。 */
    private void notifyCreated(TradeOrder order) {
        try {
            sideEffectService.onCreated(order);
        } catch (RuntimeException exception) {
            log.warn("下单消息写入失败 orderNo={}: {}", order.getOrderNo(), exception.getMessage());
        }
    }

    /** 购物车结算试算：金额按商品价格快照计算，前端只做展示。 */
    public OrderPreview previewFromCart(Long userId, Long userCouponId) {
        List<CartItem> cartItems = cartMapper.selectList(new LambdaQueryWrapper<CartItem>().eq(CartItem::getUserId, userId).eq(CartItem::getSelected, 1));
        if (cartItems.isEmpty()) throw new BusinessException("请先选择要结算的商品");
        BigDecimal amount = BigDecimal.ZERO;
        for (CartItem item : cartItems) {
            Product product = productMapper.selectById(item.getProductId());
            if (product == null || product.getStatus() == null || product.getStatus() != 1) throw new BusinessException("购物车中存在已下架商品，请先移除");
            amount = amount.add(product.getPrice().multiply(BigDecimal.valueOf(item.getQuantity())));
        }
        return couponService.preview(userId, amount, userCouponId);
    }

    /**
     * 我的订单分页。状态过滤下推到 SQL，前端页签切换不再靠内存过滤全量列表。
     */
    public PageResult<TradeOrder> page(Long userId, int page, int size, String status) {
        LambdaQueryWrapper<TradeOrder> wrapper = new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getUserId, userId)
                .eq(status != null && !status.isBlank(), TradeOrder::getStatus, status)
                .orderByDesc(TradeOrder::getId);
        return PageResult.of(orderMapper.selectPage(new Page<>(Math.max(1, page), pageSize(size)), wrapper));
    }

    /** 页签角标：ALL 为各状态之和，其余按状态返回，缺失状态由前端补 0。 */
    public Map<String, Long> statusCounts(Long userId) {
        Map<String, Long> counts = new LinkedHashMap<>();
        long total = 0;
        for (TradeOrderMapper.StatusCount row : orderMapper.countByStatus(userId)) {
            counts.put(row.getStatus(), row.getTotal());
            total += row.getTotal();
        }
        counts.put("ALL", total);
        return counts;
    }

    /** AI 工具只取最近若干单：原来是把用户全部订单读进内存再 limit。 */
    public List<TradeOrder> recent(Long userId, String status, int limit) {
        return orderMapper.selectList(new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getUserId, userId)
                .eq(status != null && !status.isBlank(), TradeOrder::getStatus, status)
                .orderByDesc(TradeOrder::getId)
                .last("LIMIT " + Math.min(Math.max(1, limit), 50)));
    }

    private static int pageSize(int size) { return Math.min(Math.max(1, size), 50); }

    public OrderView detail(Long userId, Long id) { TradeOrder order = orderMapper.selectById(id); if (order == null) throw new BusinessException(404, "订单不存在"); if (!userId.equals(order.getUserId())) throw new BusinessException(403, "无权访问该订单"); return new OrderView(order, itemMapper.selectList(new LambdaQueryWrapper<OrderItem>().eq(OrderItem::getOrderId, id))); }
    @Transactional public void cancel(Long userId, Long id) { OrderView view = detail(userId, id); if (orderMapper.cancelIfPending(id) != 1) throw new BusinessException("当前订单不可取消"); for (OrderItem item : view.items()) restoreStock(item); couponService.release(id); }

    /** 确认收货只做状态条件更新，不整行回写，避免覆盖同一订单的其它并发写。 */
    @Transactional
    public void confirm(Long userId, Long id) {
        TradeOrder order = orderMapper.selectById(id);
        if (order == null) throw new BusinessException(404, "订单不存在");
        if (!userId.equals(order.getUserId())) throw new BusinessException(403, "无权访问该订单");
        if (orderMapper.completeIfShipped(id, LocalDateTime.now()) != 1) throw new BusinessException("当前订单不可确认收货");
        logisticsService.deliver(id);
    }

    @Transactional public boolean closeExpired(Long id) { TradeOrder order = orderMapper.selectById(id); if (order == null || orderMapper.cancelIfPending(id) != 1) return false; List<OrderItem> items = itemMapper.selectList(new LambdaQueryWrapper<OrderItem>().eq(OrderItem::getOrderId, id)); for (OrderItem item : items) restoreStock(item); couponService.release(id); return true; }
    public List<TradeOrder> expiredUnpaid(LocalDateTime deadline) { return orderMapper.selectList(new LambdaQueryWrapper<TradeOrder>().eq(TradeOrder::getStatus, "PENDING_PAYMENT").lt(TradeOrder::getCreatedAt, deadline).orderByAsc(TradeOrder::getId).last("LIMIT 100")); }

    /** 回补库存同样只写库存表，商品表由投影刷新，避免两条写入路径算出不同结果。 */
    private void restoreStock(OrderItem item) { stockService.replenish(item.getProductId(), item.getQuantity()); }
}

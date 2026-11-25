package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.common.BusinessException;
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
import com.example.mall.mq.OrderCreateCommand;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class OrderTransactionalService {
    private final TradeOrderMapper orderMapper;
    private final OrderItemMapper itemMapper;
    private final ProductMapper productMapper;
    private final CartItemMapper cartMapper;
    private final UserAddressMapper addressMapper;
    private final StockService stockService;
    private final CouponService couponService;

    public OrderTransactionalService(TradeOrderMapper orderMapper, OrderItemMapper itemMapper,
                                     ProductMapper productMapper, CartItemMapper cartMapper,
                                     UserAddressMapper addressMapper, StockService stockService,
                                     CouponService couponService) {
        this.orderMapper = orderMapper;
        this.itemMapper = itemMapper;
        this.productMapper = productMapper;
        this.cartMapper = cartMapper;
        this.addressMapper = addressMapper;
        this.stockService = stockService;
        this.couponService = couponService;
    }

    @Transactional
    public TradeOrder create(OrderCreateCommand command) {
        TradeOrder existing = findByRequestNo(command.userId(), command.requestNo());
        if (existing != null) return existing;
        verifyAddress(command.userId(), command.addressId());
        if (command.items() == null || command.items().isEmpty()) throw new BusinessException("请先选择要结算的商品");

        List<Product> products = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (OrderCreateCommand.Item item : command.items()) {
            Product product = productMapper.selectById(item.productId());
            if (product == null || product.getStatus() != 1) throw new BusinessException("商品不可购买");
            if (item.quantity() == null || item.quantity() < 1 || item.quantity() > product.getStock()) {
                throw new BusinessException(product.getName() + "库存不足");
            }
            products.add(product);
            total = total.add(product.getPrice().multiply(BigDecimal.valueOf(item.quantity())));
        }
        if (products.stream().map(Product::getSellerId).filter(Objects::nonNull).distinct().count() > 1) {
            throw new BusinessException("暂不支持跨商家合并结算，请分别选择同一商家的商品下单");
        }
        // 券在扣库存前复核：归属、状态、有效期、门槛、折后至少 0.01 元
        CouponService.Quote quote = command.userCouponId() == null ? null
                : couponService.quote(command.userId(), command.userCouponId(), total);
        for (int i = 0; i < products.size(); i++) decreaseStock(products.get(i), command.items().get(i).quantity());

        TradeOrder order = newOrder(command, total, quote);
        orderMapper.insert(order);
        if (quote != null && !couponService.lock(quote.userCouponId(), command.userId(), order.getId(), order.getOrderNo())) {
            // 并发下券已被别的订单锁定：抛异常回滚，库存与订单一起撤回
            throw new BusinessException("优惠券已被使用或已过期，请重新选择");
        }
        for (int i = 0; i < products.size(); i++) {
            insertItem(order, products.get(i), command.items().get(i).quantity());
            Long cartItemId = command.items().get(i).cartItemId();
            if (cartItemId != null) cartMapper.deleteById(cartItemId);
        }
        return order;
    }

    public TradeOrder findByRequestNo(Long userId, String requestNo) {
        if (userId == null || requestNo == null || requestNo.isBlank()) return null;
        return orderMapper.selectOne(new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getUserId, userId).eq(TradeOrder::getRequestNo, requestNo));
    }

    private void verifyAddress(Long userId, Long addressId) {
        UserAddress address = addressMapper.selectById(addressId);
        if (address == null || !userId.equals(address.getUserId())) throw new BusinessException(403, "收货地址无效或不属于当前用户");
    }

    /** 扣减只走库存表：条件更新保证不超卖，商品表由 StockService 同事务投影。 */
    private void decreaseStock(Product product, int quantity) {
        stockService.deduct(product.getId(), product.getName(), quantity);
    }

    private TradeOrder newOrder(OrderCreateCommand command, BigDecimal total, CouponService.Quote quote) {
        BigDecimal discount = quote == null ? BigDecimal.ZERO : quote.discount();
        TradeOrder order = new TradeOrder();
        order.setOrderNo(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")) + UUID.randomUUID().toString().substring(0, 8));
        order.setRequestNo(command.requestNo());
        order.setUserId(command.userId());
        order.setAddressId(command.addressId());
        order.setOriginalAmount(total);
        order.setDiscountAmount(discount);
        order.setTotalAmount(total.subtract(discount));
        if (quote != null) {
            order.setUserCouponId(quote.userCouponId());
            order.setCouponName(quote.couponName());
        }
        order.setStatus("PENDING_PAYMENT");
        order.setPaymentStatus("UNPAID");
        // 新订单明确写"无退款"，否则下单接口返回体里这两个字段为空，与库里的默认值不一致
        order.setRefundStatus("NONE");
        order.setRefundedAmount(java.math.BigDecimal.ZERO);
        order.setRemark(command.remark());
        return order;
    }

    private void insertItem(TradeOrder order, Product product, int quantity) {
        OrderItem item = new OrderItem();
        item.setOrderId(order.getId());
        item.setProductId(product.getId());
        item.setProductName(product.getName());
        item.setProductImage(product.getMainImage());
        item.setPrice(product.getPrice());
        item.setQuantity(quantity);
        item.setAmount(product.getPrice().multiply(BigDecimal.valueOf(quantity)));
        itemMapper.insert(item);
    }
}

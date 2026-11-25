package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.entity.Product;
import com.example.mall.entity.TradeOrder;
import com.example.mall.entity.UserAddress;
import com.example.mall.mapper.CartItemMapper;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.UserAddressMapper;
import com.example.mall.mq.OrderCreateCommand;
import com.example.mall.vo.OrderPreview;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;

class AgentCheckoutServiceTest {
    private static final long USER_ID = 7L;

    private final Map<String, String> store = new HashMap<>();
    private StringRedisTemplate redisTemplate;
    private ProductMapper productMapper;
    private UserAddressMapper addressMapper;
    private CartItemMapper cartItemMapper;
    private CouponService couponService;
    private OrderService orderService;
    private PaymentService paymentService;
    private AgentCheckoutService service;
    private Product product;
    private UserAddress address;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = Mockito.mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = Mockito.mock(ValueOperations.class);
        Mockito.when(redisTemplate.opsForValue()).thenReturn(ops);
        Mockito.when(ops.get(anyString())).thenAnswer(call -> store.get(call.<String>getArgument(0)));
        Mockito.doAnswer(call -> {
            store.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        Mockito.when(redisTemplate.delete(anyString()))
                .thenAnswer(call -> store.remove(call.<String>getArgument(0)) != null);

        productMapper = Mockito.mock(ProductMapper.class);
        addressMapper = Mockito.mock(UserAddressMapper.class);
        couponService = Mockito.mock(CouponService.class);
        orderService = Mockito.mock(OrderService.class);
        paymentService = Mockito.mock(PaymentService.class);
        CartItemMapper cartItemMapper = Mockito.mock(CartItemMapper.class);
        this.cartItemMapper = cartItemMapper;
        UserBehaviorService behaviorService = Mockito.mock(UserBehaviorService.class);
        service = new AgentCheckoutService(redisTemplate, new ObjectMapper(), productMapper, addressMapper,
                cartItemMapper, couponService, orderService, paymentService, behaviorService, true);

        product = new Product();
        product.setId(1L);
        product.setName("降噪耳机");
        product.setPrice(new BigDecimal("299.00"));
        product.setStock(10);
        product.setStatus(1);
        product.setSellerId(100L);

        address = new UserAddress();
        address.setId(11L);
        address.setUserId(USER_ID);
        address.setReceiver("张三");
        address.setPhone("13800001234");
        address.setProvince("浙江省");
        address.setCity("杭州市");
        address.setDistrict("西湖区");
        address.setDetail("文三路 1 号");
        address.setIsDefault(1);

        Mockito.when(productMapper.selectById(1L)).thenReturn(product);
        Mockito.when(addressMapper.selectById(11L)).thenReturn(address);
        Mockito.when(addressMapper.selectList(any())).thenReturn(List.of(address));
        // 默认没有可用券
        Mockito.when(couponService.preview(anyLong(), any(), any()))
                .thenReturn(new OrderPreview(new BigDecimal("299.00"), BigDecimal.ZERO,
                        new BigDecimal("299.00"), null, List.of()));
    }

    @Test
    void prepareSnapshotsAmountWithBestCouponWithoutCreatingOrder() {
        Mockito.when(couponService.preview(eq(USER_ID), any(), any())).thenReturn(new OrderPreview(
                new BigDecimal("598.00"), new BigDecimal("30.00"), new BigDecimal("568.00"), 5L,
                List.of(new OrderPreview.Option(5L, "满 200 减 30", new BigDecimal("200.00"),
                        new BigDecimal("30.00"), true, null, LocalDateTime.now().plusDays(7)))));

        AgentCheckoutService.Draft draft = service.prepare(USER_ID, 1L, 2, null, true, false);

        assertEquals(new BigDecimal("598.00"), draft.originalAmount());
        assertEquals(new BigDecimal("30.00"), draft.discountAmount());
        assertEquals(new BigDecimal("568.00"), draft.payableAmount());
        assertEquals(5L, draft.userCouponId());
        assertEquals("张三", draft.receiver());
        assertTrue(draft.addressText().contains("文三路"));
        // 草稿阶段只写 Redis，不创建订单
        Mockito.verifyNoInteractions(orderService);
        assertTrue(store.containsKey("mall:agent:checkout:" + USER_ID + ":" + draft.token()));
    }

    @Test
    void prepareRejectsWhenStockIsNotEnough() {
        product.setStock(1);
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.prepare(USER_ID, 1L, 3, null, true, false));
        assertTrue(exception.getMessage().contains("库存不足"));
    }

    @Test
    void prepareFromCartRejectsCrossSellerOrder() {
        Product other = new Product();
        other.setId(2L);
        other.setName("咖啡机");
        other.setPrice(new BigDecimal("199.00"));
        other.setStock(5);
        other.setStatus(1);
        other.setSellerId(200L);
        Mockito.when(productMapper.selectById(2L)).thenReturn(other);
        Mockito.when(cartItemMapper.selectList(any())).thenReturn(List.of(cartItem(31L, 1L, 1), cartItem(32L, 2L, 1)));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.prepareFromCart(USER_ID, null, true, false));
        assertTrue(exception.getMessage().contains("跨商家"));
        Mockito.verifyNoInteractions(orderService);
    }

    @Test
    void prepareRejectsAddressOfAnotherUser() {
        UserAddress foreign = new UserAddress();
        foreign.setId(99L);
        foreign.setUserId(8L);
        Mockito.when(addressMapper.selectById(99L)).thenReturn(foreign);
        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.prepare(USER_ID, 1L, 1, 99L, true, false)).getCode());
    }

    @Test
    void prepareFailsWhenUserHasNoAddress() {
        Mockito.when(addressMapper.selectList(any())).thenReturn(List.of());
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.prepare(USER_ID, 1L, 1, null, true, false));
        assertTrue(exception.getMessage().contains("收货地址"));
    }

    @Test
    void confirmCreatesOrderOnceAndConsumesDraft() {
        Mockito.when(orderService.createFromItems(anyLong(), anyString(), anyLong(), anyString(), any(), any()))
                .thenReturn(order());
        AgentCheckoutService.Draft draft = service.prepare(USER_ID, 1L, 1, null, true, false);

        AgentCheckoutService.Result result = service.confirm(USER_ID, draft.token(), false);

        assertFalse(result.paid());
        assertEquals("MALL-1", result.order().getOrderNo());
        Mockito.verify(orderService).createFromItems(eq(USER_ID), anyString(), eq(11L), anyString(), eq(null), any());
        Mockito.verifyNoInteractions(paymentService);
        // 草稿已消费，串行重放命中"不存在"分支
        assertEquals(404, assertThrows(BusinessException.class, () -> service.confirm(USER_ID, draft.token(), false)).getCode());
        Mockito.verify(orderService, Mockito.times(1))
                .createFromItems(anyLong(), anyString(), anyLong(), anyString(), any(), any());
    }

    @Test
    void confirmRejectsWhenPriceChangedAfterPrepare() {
        AgentCheckoutService.Draft draft = service.prepare(USER_ID, 1L, 1, null, true, false);
        product.setPrice(new BigDecimal("329.00"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.confirm(USER_ID, draft.token(), false));
        assertEquals(409, exception.getCode());
        assertTrue(exception.getMessage().contains("价格已变动"));
        Mockito.verify(orderService, Mockito.never())
                .createFromItems(anyLong(), anyString(), anyLong(), anyString(), any(), any());
    }

    @Test
    void priceChangeKeepsDraftSoUserCanConfirmAgain() {
        AgentCheckoutService.Draft draft = service.prepare(USER_ID, 1L, 1, null, true, false);
        product.setPrice(new BigDecimal("329.00"));
        assertThrows(BusinessException.class, () -> service.confirm(USER_ID, draft.token(), false));

        // 校验失败不该销毁草稿：再次确认仍然是"价格已变动"，而不是"已过期或已执行"
        BusinessException retry = assertThrows(BusinessException.class,
                () -> service.confirm(USER_ID, draft.token(), false));
        assertEquals(409, retry.getCode());
        assertTrue(retry.getMessage().contains("价格已变动"));
        assertTrue(store.containsKey("mall:agent:checkout:" + USER_ID + ":" + draft.token()));
    }

    @Test
    void vanishedProductDropsDraft() {
        AgentCheckoutService.Draft draft = service.prepare(USER_ID, 1L, 1, null, true, false);
        product.setStatus(0);

        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.confirm(USER_ID, draft.token(), false)).getCode());
        // 商品已下架的草稿没有重试价值，按过期处理
        assertFalse(store.containsKey("mall:agent:checkout:" + USER_ID + ":" + draft.token()));
    }

    @Test
    void confirmPaysWhenUserAsksForIt() {
        Mockito.when(orderService.createFromItems(anyLong(), anyString(), anyLong(), anyString(), any(), any()))
                .thenReturn(order());
        AgentCheckoutService.Draft draft = service.prepare(USER_ID, 1L, 1, null, true, false);

        AgentCheckoutService.Result result = service.confirm(USER_ID, draft.token(), true);

        assertTrue(result.paid());
        assertTrue(result.message().contains("演示支付"));
        Mockito.verify(paymentService).mockPay(USER_ID, "MALL-1");
    }

    @Test
    void paymentFailureKeepsCreatedOrder() {
        Mockito.when(orderService.createFromItems(anyLong(), anyString(), anyLong(), anyString(), any(), any()))
                .thenReturn(order());
        Mockito.doThrow(new BusinessException(403, "模拟支付已关闭"))
                .when(paymentService).mockPay(anyLong(), anyString());
        AgentCheckoutService.Draft draft = service.prepare(USER_ID, 1L, 1, null, true, true);

        AgentCheckoutService.Result result = service.confirm(USER_ID, draft.token(), true);

        assertFalse(result.paid());
        assertTrue(result.message().contains("订单已创建"));
        assertTrue(result.message().contains("模拟支付已关闭"));
        assertEquals("MALL-1", result.order().getOrderNo());
    }

    @Test
    void payNowIntentInDraftDoesNotChargeWhenUserOnlyConfirmsOrder() {
        Mockito.when(orderService.createFromItems(anyLong(), anyString(), anyLong(), anyString(), any(), any()))
                .thenReturn(order());
        AgentCheckoutService.Draft draft = service.prepare(USER_ID, 1L, 1, null, true, true);

        AgentCheckoutService.Result result = service.confirm(USER_ID, draft.token(), false);

        assertFalse(result.paid());
        Mockito.verifyNoInteractions(paymentService);
    }

    @Test
    void draftIsNotVisibleToAnotherUser() {
        AgentCheckoutService.Draft draft = service.prepare(USER_ID, 1L, 1, null, true, false);
        assertEquals(404, assertThrows(BusinessException.class, () -> service.confirm(8L, draft.token(), false)).getCode());
    }

    @Test
    void prepareRejectsQuantityOutOfRange() {
        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.prepare(USER_ID, 1L, 51, null, true, false)).getCode());
    }

    @Test
    void confirmSendsCartItemIdForCleanup() {
        Mockito.when(cartItemMapper.selectList(any())).thenReturn(List.of(cartItem(31L, 1L, 2)));
        Mockito.when(orderService.createFromItems(anyLong(), anyString(), anyLong(), anyString(), any(), any()))
                .thenReturn(order());

        AgentCheckoutService.Draft draft = service.prepareFromCart(USER_ID, null, true, false);
        service.confirm(USER_ID, draft.token(), false);

        ArgumentCaptor<List<OrderCreateCommand.Item>> captor = ArgumentCaptor.forClass(List.class);
        Mockito.verify(orderService).createFromItems(anyLong(), anyString(), anyLong(), anyString(), any(), captor.capture());
        assertEquals(31L, captor.getValue().get(0).cartItemId());
    }

    private com.example.mall.entity.CartItem cartItem(Long id, Long productId, int quantity) {
        com.example.mall.entity.CartItem item = new com.example.mall.entity.CartItem();
        item.setId(id);
        item.setUserId(USER_ID);
        item.setProductId(productId);
        item.setQuantity(quantity);
        item.setSelected(1);
        return item;
    }

    private TradeOrder order() {
        TradeOrder order = new TradeOrder();
        order.setId(1001L);
        order.setOrderNo("MALL-1");
        order.setStatus("PENDING_PAYMENT");
        order.setPaymentStatus("UNPAID");
        order.setTotalAmount(new BigDecimal("299.00"));
        return order;
    }
}

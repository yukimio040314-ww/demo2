package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.dto.ReviewRequests;
import com.example.mall.entity.OrderItem;
import com.example.mall.entity.Product;
import com.example.mall.entity.ProductReview;
import com.example.mall.entity.TradeOrder;
import com.example.mall.entity.User;
import com.example.mall.mapper.AfterSaleMapper;
import com.example.mall.mapper.OrderItemMapper;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.ProductReviewMapper;
import com.example.mall.mapper.TradeOrderMapper;
import com.example.mall.mapper.UserMapper;
import com.example.mall.vo.ReviewView;
import com.example.mall.vo.ReviewViews;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

class ReviewServiceTest {
    /** 纯单元测试没有 MyBatis 上下文，LambdaUpdateWrapper 需要先注册实体元数据才能解析列名。 */
    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), ProductReview.class);
    }

    private ProductReviewMapper reviewMapper;
    private OrderItemMapper itemMapper;
    private TradeOrderMapper orderMapper;
    private ProductMapper productMapper;
    private AfterSaleMapper afterSaleMapper;
    private UserMapper userMapper;
    private ReviewService service;

    private final AtomicReference<ProductReview> stored = new AtomicReference<>();
    private TradeOrder order;

    @BeforeEach
    void setUp() {
        reviewMapper = Mockito.mock(ProductReviewMapper.class);
        itemMapper = Mockito.mock(OrderItemMapper.class);
        orderMapper = Mockito.mock(TradeOrderMapper.class);
        productMapper = Mockito.mock(ProductMapper.class);
        afterSaleMapper = Mockito.mock(AfterSaleMapper.class);
        userMapper = Mockito.mock(UserMapper.class);
        service = new ReviewService(reviewMapper, itemMapper, orderMapper, productMapper,
                afterSaleMapper, userMapper, Mockito.mock(AuditService.class));

        OrderItem item = new OrderItem();
        item.setId(10L);
        item.setOrderId(100L);
        item.setProductId(1L);
        item.setProductName("降噪耳机");
        item.setAmount(new BigDecimal("299.00"));
        Mockito.when(itemMapper.selectById(10L)).thenReturn(item);

        order = new TradeOrder();
        order.setId(100L);
        order.setOrderNo("2026111000000000000001");
        order.setUserId(7L);
        order.setStatus("COMPLETED");
        order.setTotalAmount(new BigDecimal("299.00"));
        order.setCompletedAt(LocalDateTime.now().minusDays(1));
        Mockito.when(orderMapper.selectById(100L)).thenReturn(order);

        Product product = new Product();
        product.setId(1L);
        product.setSellerId(2L);
        Mockito.when(productMapper.selectById(1L)).thenReturn(product);

        User buyer = new User();
        buyer.setId(7L);
        buyer.setUsername("buyer");
        Mockito.when(userMapper.selectById(7L)).thenReturn(buyer);

        Mockito.when(reviewMapper.insert(any(ProductReview.class))).thenAnswer(call -> {
            ProductReview review = call.getArgument(0);
            review.setId(1L);
            review.setCreatedAt(LocalDateTime.now());
            stored.set(review);
            return 1;
        });
        Mockito.when(reviewMapper.selectById(1L)).thenAnswer(call -> stored.get());
    }

    @Test
    void submitsReviewForCompletedOrder() {
        ReviewView view = service.submit(7L, new ReviewRequests.Save(10L, 5, "降噪确实好", false));
        assertEquals(1L, view.id());
        assertEquals("b***r", view.nickname());
        assertEquals("VISIBLE", view.status());
        assertEquals(2L, stored.get().getSellerId());
    }

    @Test
    void rejectsOtherUsersOrder() {
        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.submit(8L, new ReviewRequests.Save(10L, 5, "不错", false))).getCode());
    }

    @Test
    void rejectsOrderNotCompleted() {
        order.setStatus("SHIPPED");
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.submit(7L, new ReviewRequests.Save(10L, 5, "不错", false)));
        assertTrue(exception.getMessage().contains("订单完成后"));
    }

    /** 角标只数本店、可见、未回复；条件写进 wrapper，避免把隐藏或已回复的也算进去。 */
    @Test
    @SuppressWarnings("unchecked")
    void pendingReplyCountsOnlyVisibleUnrepliedReviews() {
        Mockito.when(reviewMapper.selectCount(any())).thenReturn(3L);
        assertEquals(3L, service.sellerPendingReply(2L));

        org.mockito.ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper> captor =
                org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        Mockito.verify(reviewMapper).selectCount(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertTrue(sql.contains("seller_id"));
        assertTrue(sql.contains("status"));
        assertTrue(sql.contains("reply_content"));
    }

    @Test
    void rejectsDuplicateReview() {
        Mockito.when(reviewMapper.insert(any(ProductReview.class))).thenThrow(new DuplicateKeyException("uk_review_item"));
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.submit(7L, new ReviewRequests.Save(10L, 5, "不错", false)));
        assertTrue(exception.getMessage().contains("已评价过"));
    }

    @Test
    void rejectsFullyRefundedOrder() {
        com.example.mall.entity.AfterSale refund = new com.example.mall.entity.AfterSale();
        refund.setType("REFUND");
        refund.setStatus("APPROVED");
        refund.setAmount(new BigDecimal("299.00"));
        Mockito.when(afterSaleMapper.selectList(any())).thenReturn(List.of(refund));
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.submit(7L, new ReviewRequests.Save(10L, 5, "不错", false)));
        assertTrue(exception.getMessage().contains("全额退款"));
    }

    @Test
    void rejectsExpiredWindow() {
        order.setCompletedAt(LocalDateTime.now().minusDays(31));
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.submit(7L, new ReviewRequests.Save(10L, 5, "不错", false)));
        assertTrue(exception.getMessage().contains("评价期限"));
    }

    @Test
    void anonymousReviewHidesIdentity() {
        ReviewView view = service.submit(7L, new ReviewRequests.Save(10L, 4, "还可以", true));
        assertTrue(view.anonymous());
        assertEquals("匿名用户", view.nickname());
        assertFalse(view.nickname().contains("buyer"));
    }

    @Test
    void replyRejectsOtherSeller() {
        stored.set(review(2L));
        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.reply(3L, 1L, "感谢支持")).getCode());
    }

    @Test
    void replyOnlyOnce() {
        stored.set(review(2L));
        Mockito.when(reviewMapper.update(any(), any())).thenReturn(0);
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.reply(2L, 1L, "感谢支持"));
        assertTrue(exception.getMessage().contains("已回复过"));
    }

    @Test
    void hideRequiresReason() {
        stored.set(review(2L));
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.changeStatus(3L, 1L, 0, "  "));
        assertTrue(exception.getMessage().contains("必须填写原因"));
    }

    @Test
    void appendOnlyOnce() {
        stored.set(review(2L));
        Mockito.when(reviewMapper.update(any(), any())).thenReturn(0);
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.append(7L, 1L, "用了一个月再来追评"));
        assertTrue(exception.getMessage().contains("已追评过"));
    }

    @Test
    void summaryAveragesVisibleReviewsOnly() {
        ProductReviewMapper.RatingCount five = new ProductReviewMapper.RatingCount();
        five.setRating(5);
        five.setTotal(3L);
        ProductReviewMapper.RatingCount three = new ProductReviewMapper.RatingCount();
        three.setRating(3);
        three.setTotal(1L);
        Mockito.when(reviewMapper.countByRating(1L)).thenReturn(List.of(five, three));

        ReviewViews.Summary summary = service.summary(1L);
        assertEquals(4L, summary.total());
        assertEquals(new BigDecimal("4.5"), summary.average());
        // 分布按 5 星到 1 星降序，缺失星级补 0
        assertEquals(5, summary.distribution().get(0).rating());
        assertEquals(3L, summary.distribution().get(0).total());
        assertEquals(0L, summary.distribution().get(1).total());
        assertEquals(1, summary.distribution().get(4).rating());
    }

    private ProductReview review(Long sellerId) {
        ProductReview review = new ProductReview();
        review.setId(1L);
        review.setUserId(7L);
        review.setSellerId(sellerId);
        review.setStatus("VISIBLE");
        review.setRating(5);
        review.setContent("很好");
        return review;
    }
}

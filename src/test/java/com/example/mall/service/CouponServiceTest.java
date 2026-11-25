package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.entity.Coupon;
import com.example.mall.entity.UserCoupon;
import com.example.mall.mapper.CouponMapper;
import com.example.mall.mapper.UserCouponMapper;
import com.example.mall.vo.OrderPreview;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 优惠券规则验收（对应设计文档 5.4 的金额口径与状态机）。 */
class CouponServiceTest {

    private CouponMapper couponMapper;
    private UserCouponMapper userCouponMapper;
    private CouponService service;

    @BeforeEach
    void setUp() {
        couponMapper = Mockito.mock(CouponMapper.class);
        userCouponMapper = Mockito.mock(UserCouponMapper.class);
        service = new CouponService(couponMapper, userCouponMapper, Mockito.mock(AuditService.class));
    }

    private Coupon coupon(String threshold, String discount) {
        return coupon(10L, threshold, discount);
    }

    private Coupon coupon(long id, String threshold, String discount) {
        Coupon coupon = new Coupon();
        coupon.setId(id);
        coupon.setSellerId(2L);
        coupon.setName("满 " + threshold + " 减 " + discount);
        coupon.setThresholdAmount(new BigDecimal(threshold));
        coupon.setDiscountAmount(new BigDecimal(discount));
        coupon.setTotalQuantity(100);
        coupon.setClaimedQuantity(0);
        coupon.setPerUserLimit(1);
        coupon.setStartAt(LocalDateTime.now().minusDays(1));
        coupon.setEndAt(LocalDateTime.now().plusDays(7));
        coupon.setStatus(1);
        return coupon;
    }

    private UserCoupon owned(long id, long userId, String status, LocalDateTime expireAt) {
        return owned(id, userId, 10L, status, expireAt);
    }

    private UserCoupon owned(long id, long userId, long couponId, String status, LocalDateTime expireAt) {
        UserCoupon item = new UserCoupon();
        item.setId(id);
        item.setCouponId(couponId);
        item.setUserId(userId);
        item.setStatus(status);
        item.setExpireAt(expireAt);
        return item;
    }

    @Test
    void quoteRejectsBelowThreshold() {
        Mockito.when(userCouponMapper.selectById(1L)).thenReturn(owned(1L, 7L, "AVAILABLE", LocalDateTime.now().plusDays(1)));
        Mockito.when(couponMapper.selectById(10L)).thenReturn(coupon("300", "50"));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.quote(7L, 1L, new BigDecimal("299.00")));
        assertTrue(error.getMessage().contains("未达到使用门槛"), error.getMessage());
    }

    @Test
    void quoteRejectsOtherUsersCoupon() {
        Mockito.when(userCouponMapper.selectById(1L)).thenReturn(owned(1L, 99L, "AVAILABLE", LocalDateTime.now().plusDays(1)));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.quote(7L, 1L, new BigDecimal("500.00")));
        assertEquals(403, error.getCode());
    }

    @Test
    void quoteRejectsLockedOrExpiredCoupon() {
        Mockito.when(userCouponMapper.selectById(1L)).thenReturn(owned(1L, 7L, "LOCKED", LocalDateTime.now().plusDays(1)));
        assertThrows(BusinessException.class, () -> service.quote(7L, 1L, new BigDecimal("500.00")));

        Mockito.when(userCouponMapper.selectById(2L)).thenReturn(owned(2L, 7L, "AVAILABLE", LocalDateTime.now().minusMinutes(1)));
        BusinessException expired = assertThrows(BusinessException.class,
                () -> service.quote(7L, 2L, new BigDecimal("500.00")));
        assertTrue(expired.getMessage().contains("已过期"), expired.getMessage());
    }

    @Test
    void quoteCapsDiscountSoPayableStaysPositive() {
        Mockito.when(userCouponMapper.selectById(1L)).thenReturn(owned(1L, 7L, "AVAILABLE", LocalDateTime.now().plusDays(1)));
        Mockito.when(couponMapper.selectById(10L)).thenReturn(coupon("10", "30"));

        CouponService.Quote quote = service.quote(7L, 1L, new BigDecimal("20.00"));
        // 优惠不得把应付压到 0：最多抵到 19.99
        assertEquals(new BigDecimal("19.99"), quote.discount());
    }

    @Test
    void quoteAppliesFixedDiscountWithinThreshold() {
        Mockito.when(userCouponMapper.selectById(1L)).thenReturn(owned(1L, 7L, "AVAILABLE", LocalDateTime.now().plusDays(1)));
        Mockito.when(couponMapper.selectById(10L)).thenReturn(coupon("150", "30"));

        CouponService.Quote quote = service.quote(7L, 1L, new BigDecimal("200.00"));
        assertEquals(new BigDecimal("30.00"), quote.discount());
        assertEquals("满 150 减 30", quote.couponName());
    }

    @Test
    void previewMarksUsableAndReasons() {
        Mockito.when(userCouponMapper.selectList(Mockito.any())).thenReturn(List.of(
                owned(1L, 7L, 10L, "AVAILABLE", LocalDateTime.now().plusDays(1)),
                owned(2L, 7L, 11L, "AVAILABLE", LocalDateTime.now().plusDays(1))));
        Mockito.when(couponMapper.selectBatchIds(Mockito.any())).thenReturn(List.of(
                coupon(10L, "100", "10"), coupon(11L, "600", "120")));

        OrderPreview preview = service.preview(7L, new BigDecimal("500.00"), null);

        assertEquals(new BigDecimal("500.00"), preview.originalAmount());
        assertEquals(new BigDecimal("0.00"), preview.discountAmount());
        assertEquals(new BigDecimal("500.00"), preview.payableAmount());
        assertEquals(1L, preview.bestUserCouponId());
        OrderPreview.Option unusable = preview.coupons().stream().filter(option -> !option.usable()).findFirst().orElseThrow();
        assertTrue(unusable.reason().contains("还差"), unusable.reason());
    }

    @Test
    void previewAppliesSelectedCoupon() {
        Mockito.when(userCouponMapper.selectList(Mockito.any())).thenReturn(List.of(
                owned(1L, 7L, "AVAILABLE", LocalDateTime.now().plusDays(1))));
        Mockito.when(couponMapper.selectBatchIds(Mockito.any())).thenReturn(List.of(coupon("100", "10")));

        OrderPreview preview = service.preview(7L, new BigDecimal("260.00"), 1L);
        assertEquals(new BigDecimal("10.00"), preview.discountAmount());
        assertEquals(new BigDecimal("250.00"), preview.payableAmount());
    }

    @Test
    void claimRejectsWhenPerUserLimitReached() {
        Mockito.when(couponMapper.selectById(10L)).thenReturn(coupon("100", "10"));
        Mockito.when(userCouponMapper.selectList(Mockito.any())).thenReturn(List.of(
                owned(1L, 7L, "USED", LocalDateTime.now().minusDays(1))));

        BusinessException error = assertThrows(BusinessException.class, () -> service.claim(7L, 10L));
        assertTrue(error.getMessage().contains("每人限领"), error.getMessage());
    }

    @Test
    void claimRejectsWhenSoldOut() {
        Coupon soldOut = coupon("100", "10");
        soldOut.setTotalQuantity(50);
        soldOut.setClaimedQuantity(50);
        Mockito.when(couponMapper.selectById(10L)).thenReturn(soldOut);
        Mockito.when(couponMapper.claimSlot(10L)).thenReturn(0);

        BusinessException error = assertThrows(BusinessException.class, () -> service.claim(7L, 10L));
        assertTrue(error.getMessage().contains("已领完"), error.getMessage());
    }

    @Test
    void claimWritesUserCouponWithTemplateExpiry() {
        Coupon template = coupon("100", "10");
        Mockito.when(couponMapper.selectById(10L)).thenReturn(template);
        Mockito.when(couponMapper.claimSlot(10L)).thenReturn(1);

        service.claim(7L, 10L);

        Mockito.verify(userCouponMapper).insert(Mockito.argThat((UserCoupon item) ->
                item.getUserId() == 7L && "AVAILABLE".equals(item.getStatus())
                        && item.getExpireAt().equals(template.getEndAt())
                        && item.getClaimSeq() == 1));
    }

    @Test
    void sellerCannotChangeAnotherSellersCoupon() {
        Coupon template = coupon("100", "10");
        Mockito.when(couponMapper.selectById(10L)).thenReturn(template);

        BusinessException error = assertThrows(BusinessException.class, () -> service.changeStatus(99L, 10L, 0));
        assertEquals(403, error.getCode());
    }

    @Test
    void createRejectsDiscountGreaterThanThreshold() {
        var request = new com.example.mall.dto.CouponRequests.Save("满 50 减 80", new BigDecimal("50"), new BigDecimal("80"),
                10, 1, LocalDateTime.now(), LocalDateTime.now().plusDays(3));
        BusinessException error = assertThrows(BusinessException.class, () -> service.create(2L, request));
        assertTrue(error.getMessage().contains("不能大于使用门槛"), error.getMessage());
    }

    @Test
    void lockReturnsFalseWhenConditionalUpdateMisses() {
        Mockito.when(userCouponMapper.lock(1L, 7L, 5L, "O5")).thenReturn(0);
        assertFalse(service.lock(1L, 7L, 5L, "O5"));

        Mockito.when(userCouponMapper.lock(2L, 7L, 5L, "O5")).thenReturn(1);
        assertTrue(service.lock(2L, 7L, 5L, "O5"));
    }

    @Test
    void mineHidesCouponWhoseTemplateWasDeleted() {
        Mockito.when(userCouponMapper.selectList(Mockito.any())).thenReturn(List.of(
                owned(1L, 7L, "AVAILABLE", LocalDateTime.now().plusDays(3))));
        Mockito.when(couponMapper.selectBatchIds(Mockito.any())).thenReturn(List.of());

        assertTrue(service.mine(7L, null).isEmpty());
        assertNull(null);
    }

    @Test
    void deletePhysicallyRemovesCouponNobodyClaimed() {
        Mockito.when(couponMapper.selectById(10L)).thenReturn(coupon(10L, "100", "10"));
        Mockito.when(userCouponMapper.selectCount(Mockito.any())).thenReturn(0L);

        assertEquals("DELETED", service.delete(2L, 10L));
        Mockito.verify(couponMapper).deleteById(10L);
        Mockito.verify(couponMapper, Mockito.never()).softDelete(Mockito.anyLong());
    }

    @Test
    void deleteSoftHidesCouponAlreadyClaimed() {
        Mockito.when(couponMapper.selectById(10L)).thenReturn(coupon(10L, "100", "10"));
        Mockito.when(userCouponMapper.selectCount(Mockito.any())).thenReturn(2L);
        Mockito.when(couponMapper.softDelete(10L)).thenReturn(1);

        assertEquals("HIDDEN", service.delete(2L, 10L));
        Mockito.verify(couponMapper, Mockito.never()).deleteById(Mockito.anyLong());
    }

    @Test
    void deleteRejectsCouponOwnedByAnotherSeller() {
        Mockito.when(couponMapper.selectById(10L)).thenReturn(coupon(10L, "100", "10"));

        assertEquals(403, assertThrows(BusinessException.class, () -> service.delete(99L, 10L)).getCode());
    }

    @Test
    void deleteRejectsAlreadyHiddenCoupon() {
        Coupon hidden = coupon(10L, "100", "10");
        hidden.setDeletedAt(LocalDateTime.now());
        Mockito.when(couponMapper.selectById(10L)).thenReturn(hidden);

        assertEquals(404, assertThrows(BusinessException.class, () -> service.delete(2L, 10L)).getCode());
    }
}

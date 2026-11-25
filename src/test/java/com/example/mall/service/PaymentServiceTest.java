package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.dto.PaymentRequests;
import com.example.mall.entity.PaymentRecord;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.OrderItemMapper;
import com.example.mall.mapper.PaymentRecordMapper;
import com.example.mall.mapper.TradeOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;

class PaymentServiceTest {
    private static final String SECRET = "secret";
    private static final long TOLERANCE = 300L;

    private TradeOrderMapper orders;
    private PaymentRecordMapper payments;
    private StockService stockService;
    private OrderItemMapper items;
    private UserBehaviorService behaviors;
    private PaymentReplayGuard replayGuard;
    private PaymentCallbackAuditService auditService;
    private OrderSideEffectService sideEffects;
    private PaymentService service;
    private TradeOrder pendingOrder;

    @BeforeEach
    void setUp() {
        orders = Mockito.mock(TradeOrderMapper.class);
        payments = Mockito.mock(PaymentRecordMapper.class);
        stockService = Mockito.mock(StockService.class);
        items = Mockito.mock(OrderItemMapper.class);
        behaviors = Mockito.mock(UserBehaviorService.class);
        replayGuard = Mockito.mock(PaymentReplayGuard.class);
        auditService = Mockito.mock(PaymentCallbackAuditService.class);
        sideEffects = Mockito.mock(OrderSideEffectService.class);
        service = new PaymentService(orders, payments, stockService, items, behaviors, replayGuard, auditService,
                Mockito.mock(CouponService.class), sideEffects, SECRET, TOLERANCE, true);
        pendingOrder = new TradeOrder();
        pendingOrder.setId(1L);
        pendingOrder.setOrderNo("O1");
        pendingOrder.setStatus("PENDING_PAYMENT");
        pendingOrder.setPaymentStatus("UNPAID");
        pendingOrder.setTotalAmount(new BigDecimal("10.00"));
        Mockito.when(orders.selectOne(any())).thenReturn(pendingOrder);
        Mockito.when(orders.payIfPending(anyLong(), any())).thenReturn(1);
    }

    @Test
    void rejectsAmountMismatchBeforeChangingOrder() {
        PaymentRequests.Callback request = callback("O1", "P1", new BigDecimal("9.00"), "SUCCESS", now(), "n1");
        assertThrows(BusinessException.class, () -> service.callback(request, sign(service.canonicalPayload(request))));
        Mockito.verify(orders, Mockito.never()).payIfPending(anyLong(), any());
        Mockito.verify(auditService).recordFailure(anyString(), anyString(), any(), anyString(), anyString());
    }

    @Test
    void rejectsCallbackOutsideTimestampWindow() {
        long expired = Instant.now().getEpochSecond() - TOLERANCE - 1;
        PaymentRequests.Callback request = callback("O1", "P1", new BigDecimal("10.00"), "SUCCESS", expired, "n2");
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.callback(request, sign(service.canonicalPayload(request))));
        assertEquals(401, exception.getCode());
        Mockito.verify(replayGuard, Mockito.never()).consume(anyString(), Mockito.anyLong());
    }

    @Test
    void rejectsReplayedNonce() {
        PaymentRequests.Callback request = callback("O1", "P1", new BigDecimal("10.00"), "SUCCESS", now(), "n3");
        Mockito.doThrow(new BusinessException(409, "支付回调重复提交"))
                .when(replayGuard).consume(Mockito.eq("n3"), Mockito.anyLong());
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.callback(request, sign(service.canonicalPayload(request))));
        assertEquals(409, exception.getCode());
        Mockito.verify(orders, Mockito.never()).payIfPending(anyLong(), any());
    }

    @Test
    void rejectsSignatureFromAnotherSecret() {
        PaymentRequests.Callback request = callback("O1", "P1", new BigDecimal("10.00"), "SUCCESS", now(), "n4");
        String forged = sign(service.canonicalPayload(request), "other-secret");
        assertEquals(401, assertThrows(BusinessException.class, () -> service.callback(request, forged)).getCode());
    }

    @Test
    void acceptsValidCallbackAndMarksOrderPaid() {
        PaymentRequests.Callback request = callback("O1", "P1", new BigDecimal("10.00"), "SUCCESS", now(), "n5");
        service.callback(request, sign(service.canonicalPayload(request)));
        Mockito.verify(replayGuard).consume(Mockito.eq("n5"), Mockito.eq(TOLERANCE * 2));
        Mockito.verify(orders).payIfPending(Mockito.eq(1L), any());
        Mockito.verify(payments).insert(Mockito.<PaymentRecord>argThat(record -> "SUCCESS".equals(record.getStatus())
                && record.getCallbackCount() == 1
                && record.getRawPayload() != null));
    }

    @Test
    void keepsIdempotentWhenOrderAlreadyPaid() {
        TradeOrder paid = pendingOrder;
        paid.setStatus("PAID");
        paid.setPaymentStatus("PAID");
        PaymentRecord existing = new PaymentRecord();
        existing.setId(9L);
        existing.setOrderNo("O1");
        existing.setPaymentNo("P1");
        existing.setStatus("SUCCESS");
        Mockito.when(payments.selectOne(any())).thenReturn(existing);
        PaymentRequests.Callback request = callback("O1", "P1", new BigDecimal("10.00"), "SUCCESS", now(), "n6");
        service.callback(request, sign(service.canonicalPayload(request)));
        Mockito.verify(orders, Mockito.never()).payIfPending(anyLong(), any());
    }

    @Test
    void rejectsSecondPaymentNoWhenOrderAlreadyPaid() {
        pendingOrder.setStatus("PAID");
        pendingOrder.setPaymentStatus("PAID");
        PaymentRecord existing = new PaymentRecord();
        existing.setId(9L);
        existing.setOrderNo("O1");
        existing.setPaymentNo("P1");
        existing.setStatus("SUCCESS");
        Mockito.when(payments.selectOne(any())).thenReturn(existing);
        PaymentRequests.Callback request = callback("O1", "P2", new BigDecimal("10.00"), "SUCCESS", now(), "n8");
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.callback(request, sign(service.canonicalPayload(request))));
        assertEquals(400, exception.getCode());
        Mockito.verify(orders, Mockito.never()).payIfPending(anyLong(), any());
    }

    @Test
    void rejectsPaymentNoOwnedByAnotherOrder() {
        PaymentRecord foreign = new PaymentRecord();
        foreign.setId(9L);
        foreign.setOrderNo("O2");
        foreign.setPaymentNo("P1");
        foreign.setStatus("SUCCESS");
        Mockito.when(payments.selectOne(any())).thenReturn(null, foreign);
        PaymentRequests.Callback request = callback("O1", "P1", new BigDecimal("10.00"), "SUCCESS", now(), "n9");
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.callback(request, sign(service.canonicalPayload(request))));
        assertEquals(400, exception.getCode());
        Mockito.verify(orders, Mockito.never()).payIfPending(anyLong(), any());
    }

    @Test
    void refusesMockPayWhenDisabled() {
        PaymentService guarded = new PaymentService(orders, payments, stockService, items, behaviors, replayGuard,
                auditService, Mockito.mock(CouponService.class), sideEffects, SECRET, TOLERANCE, false);
        BusinessException exception = assertThrows(BusinessException.class, () -> guarded.mockPay(1L, "O1"));
        assertEquals(403, exception.getCode());
        Mockito.verify(orders, Mockito.never()).payIfPending(anyLong(), any());
    }

    @Test
    void releasesNonceWhenBusinessFailsSoChannelCanRetry() {
        Mockito.when(orders.payIfPending(anyLong(), any())).thenReturn(0);
        PaymentRequests.Callback request = callback("O1", "P1", new BigDecimal("10.00"), "SUCCESS", now(), "n10");
        assertThrows(BusinessException.class, () -> service.callback(request, sign(service.canonicalPayload(request))));
        Mockito.verify(replayGuard).release("n10");
    }

    @Test
    void failedNotificationDoesNotBurnNonce() {
        PaymentRequests.Callback request = callback("O1", "P1", new BigDecimal("10.00"), "FAILED", now(), "n11");
        service.callback(request, sign(service.canonicalPayload(request)));
        // 失败通知不改状态，不能占用 nonce，否则同一次交易的后续 SUCCESS 回调会被判成重放
        Mockito.verify(replayGuard, Mockito.never()).consume(anyString(), Mockito.anyLong());
    }

    @Test
    void buildsCanonicalPayloadWithFixedOrderAndScale() {
        PaymentRequests.Callback request = callback(" O1 ", "P1", new BigDecimal("10"), "success", 1700000000L, " n7 ");
        assertEquals("v1|O1|P1|10.00|SUCCESS|1700000000|n7", service.canonicalPayload(request));
    }

    private PaymentRequests.Callback callback(String orderNo, String paymentNo, BigDecimal amount, String status, long timestamp, String nonce) {
        return new PaymentRequests.Callback(orderNo, paymentNo, amount, status, timestamp, nonce);
    }

    private long now() { return Instant.now().getEpochSecond(); }

    private String sign(String payload) { return sign(payload, SECRET); }

    private String sign(String payload, String secret) {
        try {
            var mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(), "HmacSHA256"));
            return java.util.HexFormat.of().formatHex(mac.doFinal(payload.getBytes()));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}

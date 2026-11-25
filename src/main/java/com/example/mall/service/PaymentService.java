package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.common.BusinessException;
import com.example.mall.dto.PaymentRequests;
import com.example.mall.entity.OrderItem;
import com.example.mall.entity.PaymentRecord;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.OrderItemMapper;
import com.example.mall.mapper.PaymentRecordMapper;
import com.example.mall.mapper.TradeOrderMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Locale;

@Service
public class PaymentService {
    /** 签名原文版本前缀，变更原文结构时必须升级该值，避免新旧报文混签。 */
    static final String SIGNATURE_VERSION = "v1";
    private static final int AMOUNT_SCALE = 2;

    private final TradeOrderMapper orderMapper;
    private final PaymentRecordMapper paymentMapper;
    private final StockService stockService;
    private final OrderItemMapper itemMapper;
    private final UserBehaviorService behaviorService;
    private final PaymentReplayGuard replayGuard;
    private final PaymentCallbackAuditService auditService;
    private final CouponService couponService;
    private final OrderSideEffectService sideEffectService;
    private final String callbackSecret;
    private final long toleranceSeconds;
    private final boolean mockEnabled;

    public PaymentService(TradeOrderMapper orderMapper, PaymentRecordMapper paymentMapper, StockService stockService, OrderItemMapper itemMapper, UserBehaviorService behaviorService,
                          PaymentReplayGuard replayGuard, PaymentCallbackAuditService auditService, CouponService couponService,
                          OrderSideEffectService sideEffectService,
                          @Value("${mall.payment.callback-secret:}") String callbackSecret,
                          @Value("${mall.payment.callback-tolerance-seconds:300}") long toleranceSeconds,
                          @Value("${mall.payment.mock-enabled:true}") boolean mockEnabled) {
        this.orderMapper = orderMapper;
        this.paymentMapper = paymentMapper;
        this.stockService = stockService;
        this.itemMapper = itemMapper;
        this.behaviorService = behaviorService;
        this.replayGuard = replayGuard;
        this.auditService = auditService;
        this.couponService = couponService;
        this.sideEffectService = sideEffectService;
        this.callbackSecret = callbackSecret;
        this.toleranceSeconds = toleranceSeconds;
        this.mockEnabled = mockEnabled;
    }

    @Transactional
    public void mockPay(Long userId, String orderNo) {
        if (!mockEnabled) throw new BusinessException(403, "模拟支付已关闭，请通过支付渠道完成付款");
        TradeOrder order = requireOrder(orderNo);
        if (!userId.equals(order.getUserId())) throw new BusinessException(403, "无权支付该订单");
        complete(order, "MOCK-" + orderNo, order.getTotalAmount(), null);
    }

    @Transactional
    public void callback(PaymentRequests.Callback request, String signature) {
        String payload = canonicalPayload(request);
        verifySignature(payload, signature);
        verifyTimestamp(request.timestamp());
        // 失败通知不改任何状态，先返回；它和后续的 SUCCESS 用的是同一个 nonce，提前占用会让成功回调被判重放
        if (!"SUCCESS".equalsIgnoreCase(request.status())) return;
        // 只有会写状态的请求才占用 nonce，且处理失败时归还，保证渠道能重投
        replayGuard.consume(request.nonce().trim(), toleranceSeconds * 2);
        try {
            complete(requireOrder(request.orderNo()), request.paymentNo(), request.amount(), payload);
        } catch (BusinessException exception) {
            replayGuard.release(request.nonce().trim());
            auditService.recordFailure(request.orderNo(), request.paymentNo(), request.amount(), exception.getMessage(), payload);
            throw exception;
        }
    }

    /**
     * 签名原文规范化：固定字段顺序、固定大小写、金额固定两位小数，使用 UTF-8 编码。
     * 格式：v1|orderNo|paymentNo|amount|STATUS|timestamp|nonce
     */
    String canonicalPayload(PaymentRequests.Callback request) {
        return String.join("|", SIGNATURE_VERSION,
                request.orderNo().trim(),
                request.paymentNo().trim(),
                normalizeAmount(request.amount()),
                request.status().trim().toUpperCase(Locale.ROOT),
                String.valueOf(request.timestamp()),
                request.nonce().trim());
    }

    private String normalizeAmount(BigDecimal amount) {
        try {
            return amount.setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY).toPlainString();
        } catch (ArithmeticException exception) {
            throw new BusinessException("支付金额精度非法，最多两位小数");
        }
    }

    private void verifyTimestamp(long timestamp) {
        long now = Instant.now().getEpochSecond();
        if (Math.abs(now - timestamp) > toleranceSeconds) throw new BusinessException(401, "支付回调时间戳超出允许窗口");
    }

    private void complete(TradeOrder order, String paymentNo, BigDecimal amount, String canonicalPayload) {
        if (order.getTotalAmount().compareTo(amount) != 0) throw new BusinessException("支付金额不匹配");
        // 分开按订单号、支付流水号查询：单条 or 条件在多行命中时 selectOne 会直接抛异常
        PaymentRecord byOrderNo = paymentMapper.selectOne(new LambdaQueryWrapper<PaymentRecord>()
                .eq(PaymentRecord::getOrderNo, order.getOrderNo()));
        PaymentRecord byPaymentNo = paymentMapper.selectOne(new LambdaQueryWrapper<PaymentRecord>()
                .eq(PaymentRecord::getPaymentNo, paymentNo));
        if (byPaymentNo != null && !order.getOrderNo().equals(byPaymentNo.getOrderNo())) {
            throw new BusinessException("支付流水已被其他订单使用");
        }
        PaymentRecord existing = byOrderNo != null ? byOrderNo : byPaymentNo;
        if (existing != null && "SUCCESS".equals(existing.getStatus()) && "PAID".equals(order.getPaymentStatus())) {
            // 同一订单已支付成功：同流水号视为重复回调直接幂等返回；不同流水号说明用户在另一渠道重复付款，
            // 不能把订单重新支付一遍，也不能让渠道无限重试，因此明确拒绝并保留原流水。
            if (paymentNo.equals(existing.getPaymentNo())) return;
            throw new BusinessException("订单已支付成功，忽略重复支付流水 " + paymentNo);
        }
        if (!"PENDING_PAYMENT".equals(order.getStatus())) throw new BusinessException("订单当前状态不可支付");

        LocalDateTime paidAt = LocalDateTime.now();
        if (orderMapper.payIfPending(order.getId(), paidAt) != 1) throw new BusinessException("订单状态已变化，请刷新后重试");
        PaymentRecord payment = existing == null ? new PaymentRecord() : existing;
        payment.setOrderNo(order.getOrderNo());
        payment.setPaymentNo(paymentNo);
        payment.setAmount(amount);
        payment.setStatus("SUCCESS");
        payment.setPaidAt(paidAt);
        payment.setCallbackAt(paidAt);
        payment.setCallbackCount((payment.getCallbackCount() == null ? 0 : payment.getCallbackCount()) + 1);
        payment.setFailReason(null);
        if (canonicalPayload != null) payment.setRawPayload(canonicalPayload);
        if (payment.getId() == null) paymentMapper.insert(payment); else paymentMapper.updateById(payment);
        // 支付成功即核销券：LOCKED → USED（未支付订单取消时会退回 AVAILABLE）
        couponService.use(order.getId());
        stockService.addSalesByOrder(order.getId());
        sideEffectService.onPaid(order);
        for (OrderItem item : itemMapper.selectList(new LambdaQueryWrapper<OrderItem>().eq(OrderItem::getOrderId, order.getId()))) {
            behaviorService.record(order.getUserId(), item.getProductId(), "PURCHASE", "{\"orderNo\":\"" + order.getOrderNo() + "\"}");
        }
    }

    private TradeOrder requireOrder(String orderNo) {
        TradeOrder order = orderMapper.selectOne(new LambdaQueryWrapper<TradeOrder>().eq(TradeOrder::getOrderNo, orderNo));
        if (order == null) throw new BusinessException(404, "订单不存在");
        return order;
    }

    private void verifySignature(String payload, String signature) {
        if (callbackSecret == null || callbackSecret.isBlank()) throw new BusinessException(503, "支付回调未启用");
        if (signature == null || signature.isBlank()) throw new BusinessException(401, "支付签名缺失");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(callbackSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] expected = HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8))).getBytes(StandardCharsets.US_ASCII);
            byte[] provided = signature.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
            if (!MessageDigest.isEqual(expected, provided)) throw new BusinessException(401, "支付签名无效");
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException("支付签名校验失败", exception);
        }
    }
}

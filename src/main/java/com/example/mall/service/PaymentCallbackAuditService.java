package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.entity.PaymentRecord;
import com.example.mall.mapper.PaymentRecordMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 支付回调审计：把失败原因、回调次数与签名原文落到支付流水。
 * 使用独立事务（REQUIRES_NEW），确保业务事务回滚后审计记录仍能保留。
 */
@Service
public class PaymentCallbackAuditService {
    private static final Logger log = LoggerFactory.getLogger(PaymentCallbackAuditService.class);
    private static final int REASON_MAX_LENGTH = 255;
    private static final int PAYLOAD_MAX_LENGTH = 512;

    private final PaymentRecordMapper paymentMapper;

    public PaymentCallbackAuditService(PaymentRecordMapper paymentMapper) { this.paymentMapper = paymentMapper; }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(String orderNo, String paymentNo, BigDecimal amount, String reason, String rawPayload) {
        try {
            PaymentRecord existing = paymentMapper.selectOne(new LambdaQueryWrapper<PaymentRecord>()
                    .eq(PaymentRecord::getOrderNo, orderNo));
            if (existing != null && "SUCCESS".equals(existing.getStatus())) return;
            PaymentRecord record = existing == null ? new PaymentRecord() : existing;
            record.setOrderNo(orderNo);
            if (record.getPaymentNo() == null) record.setPaymentNo(paymentNo);
            record.setAmount(amount);
            record.setStatus("FAILED");
            record.setFailReason(truncate(reason, REASON_MAX_LENGTH));
            record.setRawPayload(truncate(rawPayload, PAYLOAD_MAX_LENGTH));
            record.setCallbackAt(LocalDateTime.now());
            record.setCallbackCount((record.getCallbackCount() == null ? 0 : record.getCallbackCount()) + 1);
            if (record.getId() == null) paymentMapper.insert(record); else paymentMapper.updateById(record);
        } catch (RuntimeException exception) {
            // 审计失败不能掩盖原始业务异常，只记录日志供排查。
            log.warn("记录支付回调失败审计时出错，orderNo={}", orderNo, exception);
        }
    }

    private String truncate(String value, int maxLength) {
        if (value == null) return null;
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}

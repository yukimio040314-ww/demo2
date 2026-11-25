package com.example.mall.service;

import com.example.mall.common.BusinessException;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * 支付回调重放防护：nonce 通过 Redis SET NX 原子占用，占用失败即判定为重复回调。
 * Redis 不可用时按失败关闭处理（返回 503），避免在失去防重放能力的情况下继续放行回调。
 */
@Service
public class PaymentReplayGuard {
    private static final String KEY_PREFIX = "mall:payment:nonce:";

    private final StringRedisTemplate redisTemplate;

    public PaymentReplayGuard(StringRedisTemplate redisTemplate) { this.redisTemplate = redisTemplate; }

    public void consume(String nonce, long ttlSeconds) {
        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(KEY_PREFIX + nonce, "1", Duration.ofSeconds(ttlSeconds));
            if (!Boolean.TRUE.equals(acquired)) throw new BusinessException(409, "支付回调重复提交");
        } catch (DataAccessException exception) {
            throw new BusinessException(503, "支付回调校验服务暂不可用");
        }
    }

    /**
     * 归还 nonce：回调业务处理失败时调用，让渠道可以用同一报文重试。
     *
     * <p>只有"处理成功"才值得占用 nonce。若把业务失败也记成已消费，渠道的重投会被判成
     * 重复提交并永久 409，这笔支付就再也进不来。</p>
     */
    public void release(String nonce) {
        try {
            redisTemplate.delete(KEY_PREFIX + nonce);
        } catch (DataAccessException ignored) {
            // 归还失败最多让渠道多等一个时间窗，不影响正确性
        }
    }
}

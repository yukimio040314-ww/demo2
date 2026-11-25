package com.example.mall.service;

import com.example.mall.common.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * AI 提问频率限制：按用户做一分钟固定窗口计数，防止单个账号把模型配额和数据库连接打满。
 *
 * <p>Redis 不可用时放行——限流是保护措施，不应该反过来让功能整体不可用。</p>
 */
@Service
public class AiRateLimiter {
    private static final Logger log = LoggerFactory.getLogger(AiRateLimiter.class);
    private static final String KEY_PREFIX = "mall:ai:rate:";

    private final StringRedisTemplate redisTemplate;
    private final int perMinute;

    public AiRateLimiter(StringRedisTemplate redisTemplate,
                         @Value("${mall.ai.rate-limit-per-minute:30}") int perMinute) {
        this.redisTemplate = redisTemplate;
        this.perMinute = Math.max(1, perMinute);
    }

    /** 记一次提问，窗口内超限返回 429 并提示剩余等待时间。 */
    public void acquire(Long userId) {
        if (userId == null) throw new BusinessException(401, "请先登录");
        String key = KEY_PREFIX + userId + ":" + (System.currentTimeMillis() / 60_000);
        try {
            Long count = redisTemplate.opsForValue().increment(key);
            if (count == null) return;
            if (count == 1) redisTemplate.expire(key, Duration.ofMinutes(1));
            if (count > perMinute) {
                Long ttl = redisTemplate.getExpire(key);
                long wait = ttl == null || ttl <= 0 ? 60 : ttl;
                throw new BusinessException(429, "提问过于频繁，请 " + wait + " 秒后再试");
            }
        } catch (DataAccessException exception) {
            log.warn("AI 频率限制降级（Redis 不可用）：{}", exception.getMessage());
        }
    }
}

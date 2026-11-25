package com.example.mall.service;

import com.example.mall.common.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/** T2.1 单用户频率限制。 */
class AiRateLimiterTest {
    private final Map<String, Long> counters = new HashMap<>();
    private StringRedisTemplate redisTemplate;
    private AiRateLimiter limiter;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = Mockito.mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = Mockito.mock(ValueOperations.class);
        Mockito.when(redisTemplate.opsForValue()).thenReturn(ops);
        Mockito.when(ops.increment(anyString())).thenAnswer(call ->
                counters.merge(call.<String>getArgument(0), 1L, Long::sum));
        Mockito.when(redisTemplate.expire(anyString(), any(Duration.class))).thenReturn(true);
        Mockito.when(redisTemplate.getExpire(anyString())).thenReturn(42L);
        limiter = new AiRateLimiter(redisTemplate, 2);
    }

    @Test
    void allowsUntilLimitThenRejectsWithWaitTime() {
        limiter.acquire(7L);
        limiter.acquire(7L);
        BusinessException exception = assertThrows(BusinessException.class, () -> limiter.acquire(7L));
        assertEquals(429, exception.getCode());
        assertEquals("提问过于频繁，请 42 秒后再试", exception.getMessage());
    }

    @Test
    void countsPerUserSeparately() {
        limiter.acquire(7L);
        limiter.acquire(7L);
        limiter.acquire(8L);
    }

    @Test
    void redisFailureDoesNotBlockChat() {
        Mockito.when(redisTemplate.opsForValue()).thenThrow(new RedisSystemException("down", null));
        limiter.acquire(7L);
    }

    @Test
    void anonymousCallerIsRejected() {
        assertEquals(401, assertThrows(BusinessException.class, () -> limiter.acquire(null)).getCode());
    }
}

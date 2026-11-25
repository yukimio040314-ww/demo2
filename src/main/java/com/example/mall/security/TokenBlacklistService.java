package com.example.mall.security;

import com.example.mall.common.BusinessException;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;

@Service
public class TokenBlacklistService {
    private static final String KEY_PREFIX = "mall:auth:blacklist:";

    private final StringRedisTemplate redisTemplate;
    private final JwtUtil jwtUtil;

    public TokenBlacklistService(StringRedisTemplate redisTemplate, JwtUtil jwtUtil) {
        this.redisTemplate = redisTemplate;
        this.jwtUtil = jwtUtil;
    }

    public boolean isRevoked(String token) {
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(key(token)));
        } catch (DataAccessException exception) {
            throw new BusinessException(503, "认证服务暂不可用");
        }
    }

    public void revoke(String token) {
        long remainingSeconds = jwtUtil.remainingSeconds(token);
        if (remainingSeconds <= 0) return;
        try {
            redisTemplate.opsForValue().set(key(token), "1", Duration.ofSeconds(remainingSeconds));
        } catch (DataAccessException exception) {
            throw new BusinessException(503, "认证服务暂不可用");
        }
    }

    private String key(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(KEY_PREFIX.length() + digest.length * 2);
            result.append(KEY_PREFIX);
            for (byte value : digest) result.append(String.format("%02x", value));
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 不可用", exception);
        }
    }
}

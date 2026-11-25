package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * AI 会话存储。
 *
 * <p>消息以 Redis List 落库，一轮对话的「问 + 答」用一次 RPUSH 写入，命令本身原子，
 * 因此并发提问不会像原来的「读整段-改-追加-写回」那样互相覆盖；容量用 LTRIM 截断，
 * 过期靠键自身的 TTL。</p>
 *
 * <p>会话号由客户端携带，所以额外登记一个属主键：别人拿着会话号访问会收到 403，
 * 而不是在自己的命名空间里静默开出一份空会话。属主表只是提示层——
 * 真正的数据隔离仍由键里的 userId 保证，Redis 不可用时降级放行不降低安全性。</p>
 */
@Service
public class AiConversationService {
    public record Message(String role, String content) { }

    private static final Logger log = LoggerFactory.getLogger(AiConversationService.class);
    private static final String KEY_PREFIX = "mall:ai:conversation:";
    private static final String OWNER_PREFIX = "mall:ai:conversation-owner:";
    private static final Duration TTL = Duration.ofHours(2);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final int maxTurns;

    public AiConversationService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper,
                                 @Value("${mall.ai.conversation-turns:6}") int maxTurns) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.maxTurns = Math.max(1, Math.min(maxTurns, 10));
    }

    /** 校验会话归属并返回本次可用的会话号；会话号为空时新建一个。 */
    public String begin(Long userId, String conversationId) {
        if (userId == null) throw new BusinessException(401, "请先登录");
        String sessionId = conversationId == null || conversationId.isBlank()
                ? UUID.randomUUID().toString() : conversationId.trim();
        String ownerKey = OWNER_PREFIX + sessionId;
        String owner = String.valueOf(userId);
        try {
            // setIfAbsent 只在无人登记时写入，并发下不会互相覆盖属主
            if (!Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(ownerKey, owner, TTL))) {
                String current = redisTemplate.opsForValue().get(ownerKey);
                if (current != null && !current.equals(owner)) {
                    throw new BusinessException(403, "该会话不属于当前用户，请新建会话");
                }
                redisTemplate.expire(ownerKey, TTL);
            }
        } catch (DataAccessException exception) {
            log.warn("会话归属校验降级（Redis 不可用）：{}", exception.getMessage());
        }
        return sessionId;
    }

    public List<Message> history(Long userId, String conversationId) {
        try {
            List<String> values = redisTemplate.opsForList().range(key(userId, conversationId), 0, -1);
            if (values == null || values.isEmpty()) return List.of();
            List<Message> messages = new ArrayList<>(values.size());
            for (String value : values) {
                try {
                    messages.add(objectMapper.readValue(value, Message.class));
                } catch (JsonProcessingException ignored) {
                    // 单条损坏不影响其余历史
                }
            }
            return messages;
        } catch (DataAccessException exception) {
            // Redis 抖动或旧版 String 结构，按“没有历史”继续对话
            return List.of();
        }
    }

    /** 追加一轮对话：两条消息一次写入，避免并发时读到半轮历史。 */
    public void append(Long userId, String conversationId, String userMessage, String assistantMessage) {
        String key = key(userId, conversationId);
        List<String> entries = List.of(toJson(new Message("user", userMessage)),
                toJson(new Message("assistant", assistantMessage)));
        try {
            push(key, entries);
        } catch (DataAccessException exception) {
            // 旧版本把整段会话存成 String(JSON)，类型冲突时清掉旧键重写一次即可
            if (isWrongType(exception)) {
                redisTemplate.delete(key);
                try {
                    push(key, entries);
                } catch (DataAccessException retry) {
                    log.warn("会话写入失败，本次对话不保留历史：{}", retry.getMessage());
                }
            } else {
                log.warn("会话写入失败，本次对话不保留历史：{}", exception.getMessage());
            }
        }
    }

    private void push(String key, List<String> entries) {
        redisTemplate.opsForList().rightPushAll(key, entries);
        redisTemplate.opsForList().trim(key, -(long) maxTurns * 2, -1);
        redisTemplate.expire(key, TTL);
    }

    private String toJson(Message message) {
        try {
            return objectMapper.writeValueAsString(message);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("会话消息序列化失败", exception);
        }
    }

    private boolean isWrongType(DataAccessException exception) {
        return exception.getMessage() != null && exception.getMessage().contains("WRONGTYPE");
    }

    private String key(Long userId, String conversationId) {
        return KEY_PREFIX + userId + ":" + conversationId;
    }
}

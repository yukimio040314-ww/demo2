package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;

/** T2.1 会话并发：原子追加、属主校验、窗口截断。 */
class AiConversationServiceTest {
    private final Map<String, String> values = new HashMap<>();
    private final Map<String, List<String>> lists = new HashMap<>();
    private final Map<String, Duration> ttls = new HashMap<>();
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private ListOperations<String, String> listOps;
    private AiConversationService service;
    private final AtomicInteger pushFailures = new AtomicInteger();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = Mockito.mock(StringRedisTemplate.class);
        valueOps = Mockito.mock(ValueOperations.class);
        listOps = Mockito.mock(ListOperations.class);
        Mockito.when(redisTemplate.opsForValue()).thenReturn(valueOps);
        Mockito.when(redisTemplate.opsForList()).thenReturn(listOps);

        Mockito.when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenAnswer(call -> values.putIfAbsent(call.getArgument(0), call.getArgument(1)) == null);
        Mockito.when(valueOps.get(anyString())).thenAnswer(call -> values.get(call.<String>getArgument(0)));
        Mockito.when(redisTemplate.expire(anyString(), any(Duration.class))).thenAnswer(call -> {
            ttls.put(call.getArgument(0), call.getArgument(1));
            return true;
        });
        Mockito.when(redisTemplate.delete(anyString())).thenAnswer(call -> {
            lists.remove(call.<String>getArgument(0));
            return true;
        });
        Mockito.doAnswer(call -> {
            // 模拟旧版 String 结构：类型冲突时 RPUSH 直接失败，不产生任何写入
            if (pushFailures.get() > 0) {
                pushFailures.set(pushFailures.get() - 1);
                throw new RedisSystemException("WRONGTYPE Operation against a key holding the wrong kind of value", null);
            }
            lists.computeIfAbsent(call.getArgument(0), key -> new ArrayList<>()).addAll(call.getArgument(1));
            return 0L;
        }).when(listOps).rightPushAll(anyString(), any(List.class));
        Mockito.doAnswer(call -> {
            List<String> items = lists.get(call.<String>getArgument(0));
            if (items == null) return null;
            long size = items.size();
            long start = Math.max(0, size + call.<Long>getArgument(1));
            long end = size + call.<Long>getArgument(2) + 1;
            List<String> kept = new ArrayList<>(items.subList((int) start, (int) Math.min(size, end)));
            items.clear();
            items.addAll(kept);
            return null;
        }).when(listOps).trim(anyString(), anyLong(), anyLong());
        Mockito.when(listOps.range(anyString(), anyLong(), anyLong()))
                .thenAnswer(call -> new ArrayList<>(lists.getOrDefault(call.<String>getArgument(0), List.of())));

        service = new AiConversationService(redisTemplate, new ObjectMapper(), 2);
    }

    @Test
    void beginCreatesConversationWhenClientSendsNone() {
        String id = service.begin(7L, null);
        assertFalse(id.isBlank());
        assertEquals("7", values.get("mall:ai:conversation-owner:" + id));
        Mockito.verify(valueOps).setIfAbsent("mall:ai:conversation-owner:" + id, "7", Duration.ofHours(2));
    }

    @Test
    void beginRejectsConversationOwnedByAnotherUser() {
        String id = service.begin(7L, "shared");
        // 同一会话号换个人来用，应明确拒绝而不是在对方命名空间里开空会话
        assertEquals(403, assertThrows(BusinessException.class, () -> service.begin(8L, id)).getCode());
        assertEquals(id, service.begin(7L, id));
    }

    @Test
    void appendWritesOneRoundInSingleCommand() {
        service.append(7L, "c1", "推荐耳机", "这几款可以看看");
        Mockito.verify(listOps, Mockito.times(1)).rightPushAll(eq("mall:ai:conversation:7:c1"), any(List.class));
        List<AiConversationService.Message> history = service.history(7L, "c1");
        assertEquals(2, history.size());
        assertEquals("user", history.get(0).role());
        assertEquals("assistant", history.get(1).role());
    }

    @Test
    void historyKeepsOnlyConfiguredWindow() {
        service.append(7L, "c2", "第一问", "第一答");
        service.append(7L, "c2", "第二问", "第二答");
        service.append(7L, "c2", "第三问", "第三答");
        List<AiConversationService.Message> history = service.history(7L, "c2");
        // maxTurns=2 → 只留最近两轮
        assertEquals(4, history.size());
        assertEquals("第二问", history.get(0).content());
        assertEquals("第三答", history.get(3).content());
    }

    @Test
    void appendRecoversFromLegacyStringValue() {
        pushFailures.set(1);
        lists.put("mall:ai:conversation:7:c3", new ArrayList<>(List.of("legacy")));
        service.append(7L, "c3", "新问题", "新回答");
        // 旧格式（整段 JSON 存成 String）会让 RPUSH 报 WRONGTYPE，清键后重写
        Mockito.verify(redisTemplate).delete("mall:ai:conversation:7:c3");
        List<AiConversationService.Message> history = service.history(7L, "c3");
        assertEquals(2, history.size());
        assertTrue(history.get(0).content().contains("新问题"));
    }

    @Test
    void historyIsEmptyWhenRedisFails() {
        Mockito.when(listOps.range(anyString(), anyLong(), anyLong()))
                .thenThrow(new RedisSystemException("connection refused", null));
        assertTrue(service.history(7L, "c4").isEmpty());
    }
}

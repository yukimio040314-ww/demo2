package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.entity.Product;
import com.example.mall.mapper.ProductMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;

class AgentActionServiceTest {
    private final Map<String, String> store = new HashMap<>();
    private StringRedisTemplate redisTemplate;
    private ProductMapper productMapper;
    private CartService cartService;
    private AgentActionService service;
    private Product product;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = Mockito.mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = Mockito.mock(ValueOperations.class);
        Mockito.when(redisTemplate.opsForValue()).thenReturn(ops);
        Mockito.when(ops.get(anyString())).thenAnswer(call -> store.get(call.<String>getArgument(0)));
        Mockito.doAnswer(call -> {
            store.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        Mockito.when(redisTemplate.delete(anyString()))
                .thenAnswer(call -> store.remove(call.<String>getArgument(0)) != null);

        productMapper = Mockito.mock(ProductMapper.class);
        cartService = Mockito.mock(CartService.class);
        service = new AgentActionService(redisTemplate, new ObjectMapper(), productMapper, cartService);

        product = new Product();
        product.setId(1L);
        product.setName("降噪耳机");
        product.setPrice(new BigDecimal("299.00"));
        product.setStock(10);
        product.setStatus(1);
    }

    @Test
    void prepareSnapshotsPriceWithoutTouchingCart() {
        Mockito.when(productMapper.selectById(1L)).thenReturn(product);
        AgentActionService.Draft draft = service.prepare(7L, 1L, 2);
        assertEquals(new BigDecimal("598.00"), draft.amount());
        assertEquals("降噪耳机", draft.productName());
        assertTrue(store.containsKey("mall:agent:action:7:" + draft.token()));
        Mockito.verify(cartService, Mockito.never()).save(anyLong(), any());
    }

    @Test
    void prepareRejectsQuantityOutOfRange() {
        assertEquals(400, assertThrows(BusinessException.class, () -> service.prepare(7L, 1L, 51)).getCode());
    }

    @Test
    void prepareRejectsWhenStockIsNotEnough() {
        product.setStock(1);
        Mockito.when(productMapper.selectById(1L)).thenReturn(product);
        BusinessException exception = assertThrows(BusinessException.class, () -> service.prepare(7L, 1L, 2));
        assertTrue(exception.getMessage().contains("库存不足"));
    }

    @Test
    void prepareRejectsOffShelfProduct() {
        product.setStatus(0);
        Mockito.when(productMapper.selectById(1L)).thenReturn(product);
        assertEquals(404, assertThrows(BusinessException.class, () -> service.prepare(7L, 1L, 1)).getCode());
    }

    @Test
    void confirmWritesCartOnceAndConsumesDraft() {
        Mockito.when(productMapper.selectById(1L)).thenReturn(product);
        String token = service.prepare(7L, 1L, 1).token();
        service.confirm(7L, token);
        Mockito.verify(cartService, Mockito.times(1)).save(anyLong(), any());
        // 草稿已消费，串行重放命中"不存在"分支
        assertEquals(404, assertThrows(BusinessException.class, () -> service.confirm(7L, token)).getCode());
    }

    @Test
    void concurrentConfirmLosesDeleteRace() {
        Mockito.when(productMapper.selectById(1L)).thenReturn(product);
        String token = service.prepare(7L, 1L, 1).token();
        // 模拟两个请求同时读到草稿，其中一方先删掉：后到者应拿到 409 而不是重复加购
        Mockito.when(redisTemplate.delete(anyString())).thenReturn(false);
        assertEquals(409, assertThrows(BusinessException.class, () -> service.confirm(7L, token)).getCode());
        Mockito.verify(cartService, Mockito.never()).save(anyLong(), any());
    }

    @Test
    void confirmUnknownTokenIsGone() {
        assertEquals(404, assertThrows(BusinessException.class, () -> service.confirm(7L, "missing")).getCode());
    }

    @Test
    void confirmRechecksStockBeforeWriting() {
        Mockito.when(productMapper.selectById(1L)).thenReturn(product);
        String token = service.prepare(7L, 1L, 3).token();
        Product soldOut = new Product();
        soldOut.setId(1L);
        soldOut.setStatus(1);
        soldOut.setStock(1);
        Mockito.when(productMapper.selectById(1L)).thenReturn(soldOut);
        BusinessException exception = assertThrows(BusinessException.class, () -> service.confirm(7L, token));
        assertTrue(exception.getMessage().contains("库存不足"));
        Mockito.verify(cartService, Mockito.never()).save(anyLong(), any());
    }

    @Test
    void draftIsNotVisibleToAnotherUser() {
        Mockito.when(productMapper.selectById(1L)).thenReturn(product);
        String token = service.prepare(7L, 1L, 1).token();
        // 草稿键按用户隔离，他人拿到 token 也命中不到
        assertEquals(404, assertThrows(BusinessException.class, () -> service.confirm(8L, token)).getCode());
    }
}

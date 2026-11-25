package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.dto.TradeRequests;
import com.example.mall.entity.Product;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.vo.AgentActionView;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;

/**
 * Agent 写操作的两段式执行：先 {@link #prepare} 生成草稿，用户确认后 {@link #confirm} 才落库。
 *
 * <p>模型只能拿到 token，不能直接改业务数据；草稿 10 分钟过期，且确认时一次性消费，
 * 重放请求会得到 409。</p>
 */
@Service
public class AgentActionService {
    public record Draft(String token, Long userId, String type, Long productId, String productName,
                        int quantity, BigDecimal amount, String hint) { }

    private static final String KEY_PREFIX = "mall:agent:action:";
    private static final Duration TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final ProductMapper productMapper;
    private final CartService cartService;

    public AgentActionService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper,
                              ProductMapper productMapper, CartService cartService) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.productMapper = productMapper;
        this.cartService = cartService;
    }

    /** 生成草稿：只校验与快照，不写购物车。 */
    public Draft prepare(Long userId, Long productId, Integer quantity) {
        if (userId == null) throw new BusinessException(401, "请先登录");
        if (productId == null || quantity == null || quantity < 1 || quantity > 50) throw new BusinessException("商品数量无效");
        Product product = requireOnSale(productId);
        if (product.getStock() < quantity) throw new BusinessException("库存不足，当前仅剩 " + product.getStock() + " 件");
        Draft draft = new Draft(UUID.randomUUID().toString().replace("-", ""), userId, "ADD_TO_CART",
                productId, product.getName(), quantity,
                product.getPrice().multiply(BigDecimal.valueOf(quantity)),
                "确认后才会写入购物车，10 分钟内有效");
        try {
            redisTemplate.opsForValue().set(key(userId, draft.token()), objectMapper.writeValueAsString(draft), TTL);
        } catch (DataAccessException | com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new BusinessException(503, "确认服务暂不可用，请稍后重试");
        }
        return draft;
    }

    /** 确认执行：抢占删除保证一次性，再复查商品与库存后写入。 */
    public Draft confirm(Long userId, String token) {
        if (userId == null) throw new BusinessException(401, "请先登录");
        String key = key(userId, token);
        Draft draft = read(key);
        // delete 返回 false 说明已被并发请求消费，直接拒绝，避免重复加购
        if (!Boolean.TRUE.equals(redisTemplate.delete(key))) throw new BusinessException(409, "操作已被执行");
        Product product = requireOnSale(draft.productId());
        if (product.getStock() < draft.quantity()) throw new BusinessException("库存不足，当前仅剩 " + product.getStock() + " 件");
        cartService.save(userId, new TradeRequests.CartSave(draft.productId(), draft.quantity()));
        return draft;
    }

    public void cancel(Long userId, String token) {
        redisTemplate.delete(key(userId, token));
    }

    public AgentActionView toView(Draft draft) {
        return new AgentActionView(draft.token(), draft.type(), draft.productId(), draft.productName(),
                draft.quantity(), draft.amount(), draft.hint());
    }

    private Draft read(String key) {
        String value;
        try {
            value = redisTemplate.opsForValue().get(key);
        } catch (DataAccessException exception) {
            throw new BusinessException(503, "确认服务暂不可用，请稍后重试");
        }
        if (value == null || value.isBlank()) throw new BusinessException(404, "操作已过期或已执行，请重新发起");
        try {
            return objectMapper.readValue(value, Draft.class);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new BusinessException(404, "操作已过期或已执行，请重新发起");
        }
    }

    private Product requireOnSale(Long productId) {
        Product product = productMapper.selectById(productId);
        if (product == null || product.getStatus() == null || product.getStatus() != 1) {
            throw new BusinessException(404, "商品不存在或已下架");
        }
        return product;
    }

    private String key(Long userId, String token) {
        return KEY_PREFIX + userId + ":" + token;
    }
}

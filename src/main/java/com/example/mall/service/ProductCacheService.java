package com.example.mall.service;

import com.example.mall.entity.Product;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

@Service
public class ProductCacheService {
    private static final String KEY_PREFIX = "mall:product:detail:";
    private static final String LOCK_PREFIX = "mall:lock:product:detail:";
    private static final String BLOOM_KEY = "mall:bloom:product";
    private static final String BLOOM_INITIALIZED_KEY = "mall:bloom:product:initialized";
    private static final String HOT_KEY = "mall:product:hot";
    private static final String NULL_VALUE = "__NULL__";
    private static final long BLOOM_BITS = 1L << 20;
    private static final int[] BLOOM_SEEDS = {0x45d9f3b, 0x119de1f3, 0x3449b7f1};
    private static final Duration NULL_TTL = Duration.ofSeconds(60);
    private static final Duration LOCK_TTL = Duration.ofSeconds(5);
    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);
    /** 布隆判定一次完成：返回 2 表示未初始化（放行），0 表示一定不存在，1 表示可能存在。 */
    private static final DefaultRedisScript<Long> BLOOM_CHECK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) ~= '1' then return 2 end "
                    + "for i = 1, #ARGV do "
                    + "  if redis.call('getbit', KEYS[2], ARGV[i]) == 0 then return 0 end "
                    + "end "
                    + "return 1",
            Long.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public ProductCacheService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public Product getOrLoad(Long productId, Supplier<Product> loader) {
        if (productId == null) return null;
        if (!isPotentiallyExisting(productId)) return null;
        String key = key(productId);
        try {
            String cached = redisTemplate.opsForValue().get(key);
            if (cached != null) {
                if (NULL_VALUE.equals(cached)) return null;
                Product product = objectMapper.readValue(cached, Product.class);
                recordHit(productId);
                return product;
            }
        } catch (DataAccessException exception) {
            return loader.get();
        } catch (JsonProcessingException exception) {
            try {
                redisTemplate.delete(key);
            } catch (DataAccessException redisException) {
                return loader.get();
            }
        }

        String lockKey = LOCK_PREFIX + productId;
        String lockValue = UUID.randomUUID().toString();
        try {
            if (Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(lockKey, lockValue, LOCK_TTL))) {
                try {
                    Product product = loader.get();
                    cache(key, product);
                    if (product != null) recordHit(productId);
                    return product;
                } finally {
                    releaseLock(lockKey, lockValue);
                }
            }
        } catch (DataAccessException exception) {
            return loader.get();
        }

        // 没抢到锁说明别的请求正在回源：最多等 50ms（5×10ms）覆盖"马上就写好"的常见情况，
        // 超过就自己回源。等待上限压在 50ms 以内，不能像原来那样占着 Web 线程睡 1 秒。
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                Thread.sleep(10);
                String cached = redisTemplate.opsForValue().get(key);
                if (cached != null) {
                    if (NULL_VALUE.equals(cached)) return null;
                    Product product = objectMapper.readValue(cached, Product.class);
                    recordHit(productId);
                    return product;
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return loader.get();
            } catch (DataAccessException | JsonProcessingException exception) {
                return loader.get();
            }
        }
        Product product = loader.get();
        cache(key, product);
        if (product != null) recordHit(productId);
        return product;
    }

    /**
     * 预热布隆过滤器。只增不删：布隆过滤器的误判方向是"可能存在"，残留已删除商品的位
     * 只会多一次回源，而"先删共享 key 再逐位重建"会在多实例同时启动时清掉彼此已写入的位，
     * 让真实存在的商品被判成不存在。位写入合并成一次 pipeline，避免逐位往返。
     */
    public void initializeBloomFilter(Collection<Product> products) {
        try {
            if (products != null && !products.isEmpty()) {
                redisTemplate.executePipelined((RedisCallback<Object>) connection -> {
                    byte[] key = BLOOM_KEY.getBytes(StandardCharsets.UTF_8);
                    for (Product product : products) {
                        if (product == null || product.getId() == null) continue;
                        for (int seed : BLOOM_SEEDS) {
                            connection.setBit(key, bloomIndex(product.getId(), seed), true);
                        }
                    }
                    return null;
                });
            }
            redisTemplate.opsForValue().set(BLOOM_INITIALIZED_KEY, "1");
        } catch (DataAccessException ignored) {
            // 预热失败不阻塞启动：未初始化时布隆判定直接放行，回源数据库
        }
    }

    public void addToBloom(Long productId) {
        if (productId == null) return;
        try {
            addToBloomUnsafe(productId);
        } catch (DataAccessException ignored) {
            try {
                redisTemplate.delete(BLOOM_INITIALIZED_KEY);
            } catch (DataAccessException ignoredAgain) {
            }
        }
    }

    private void addToBloomUnsafe(Long productId) {
        for (int seed : BLOOM_SEEDS) {
            redisTemplate.opsForValue().setBit(BLOOM_KEY, bloomIndex(productId, seed), true);
        }
    }

    public void evict(Long productId) {
        try {
            redisTemplate.delete(key(productId));
        } catch (DataAccessException ignored) {
        }
    }

    public void warmUp(Product product) {
        if (product != null && product.getId() != null && product.getStatus() != null && product.getStatus() == 1) {
            cache(key(product.getId()), product);
        }
    }

    private void cache(String key, Product product) {
        try {
            if (product == null) {
                redisTemplate.opsForValue().set(key, NULL_VALUE, NULL_TTL);
                return;
            }
            Long productId = product.getId();
            boolean hot = productId != null && isHot(productId);
            long baseSeconds = hot ? 1800 : 600;
            long jitterSeconds = hot ? 900 : 300;
            Duration ttl = Duration.ofSeconds(baseSeconds + ThreadLocalRandom.current().nextLong(jitterSeconds + 1));
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(product), ttl);
        } catch (DataAccessException | JsonProcessingException ignored) {
        }
    }

    private void releaseLock(String lockKey, String lockValue) {
        try {
            redisTemplate.execute(RELEASE_LOCK_SCRIPT, Collections.singletonList(lockKey), lockValue);
        } catch (DataAccessException ignored) {
        }
    }

    private String key(Long productId) {
        return KEY_PREFIX + productId;
    }

    private boolean isPotentiallyExisting(Long productId) {
        try {
            Long result = redisTemplate.execute(BLOOM_CHECK_SCRIPT,
                    List.of(BLOOM_INITIALIZED_KEY, BLOOM_KEY),
                    String.valueOf(bloomIndex(productId, BLOOM_SEEDS[0])),
                    String.valueOf(bloomIndex(productId, BLOOM_SEEDS[1])),
                    String.valueOf(bloomIndex(productId, BLOOM_SEEDS[2])));
            return result == null || result != 0L;
        } catch (DataAccessException ignored) {
            return true;
        }
    }

    private long bloomIndex(Long productId, int seed) {
        long hash = productId ^ seed;
        hash ^= (hash >>> 33);
        hash *= 0xff51afd7ed558ccdl;
        hash ^= (hash >>> 33);
        hash *= 0xc4ceb9fe1a85ec53l;
        hash ^= (hash >>> 33);
        return Math.floorMod(hash, BLOOM_BITS);
    }

    private boolean isHot(Long productId) {
        try {
            Double score = redisTemplate.opsForZSet().score(HOT_KEY, String.valueOf(productId));
            return score != null && score >= 10;
        } catch (DataAccessException ignored) {
            return false;
        }
    }

    private void recordHit(Long productId) {
        try {
            Double score = redisTemplate.opsForZSet().incrementScore(HOT_KEY, String.valueOf(productId), 1);
            if (score != null && score % 100 == 0) {
                redisTemplate.opsForZSet().removeRange(HOT_KEY, 0, -1001);
            }
        } catch (DataAccessException ignored) {
        }
    }
}

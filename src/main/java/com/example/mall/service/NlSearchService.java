package com.example.mall.service;

import com.example.mall.common.PageResult;
import com.example.mall.dto.NlSearchRequest;
import com.example.mall.dto.ProductRequests;
import com.example.mall.entity.Product;
import com.example.mall.vo.NlSearchResponse;
import com.example.mall.vo.NlSearchResponse.Chip;
import com.example.mall.vo.NlSearchResponse.Resolved;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 自然语言搜索：解析 → 缓存 → 复用普通分页查询。
 *
 * <p>核心约束：解析结果只用于构造 {@link ProductRequests.Query}，最终仍调用
 * {@link ProductService#page}，因此不可能出现拼接 SQL 的路径；在售过滤由服务端硬编码。</p>
 */
@Service
public class NlSearchService {
    private static final Logger log = LoggerFactory.getLogger(NlSearchService.class);
    private static final String CACHE_PREFIX = "mall:nl:parse:v1:";
    private static final long MAX_PAGE_SIZE = 50;

    private final NlQueryParser parser;
    private final ProductService productService;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Duration cacheTtl;

    public NlSearchService(NlQueryParser parser, ProductService productService,
                           StringRedisTemplate redisTemplate, ObjectMapper objectMapper,
                           @Value("${mall.ai.nl-search.cache-minutes:10}") long cacheMinutes) {
        this.parser = parser;
        this.productService = productService;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.cacheTtl = Duration.ofMinutes(Math.max(1, cacheMinutes));
    }

    public NlSearchResponse search(NlSearchRequest request) {
        String query = NlQueryParser.normalize(request.query());
        NlQueryParser.Outcome outcome = cachedParse(query);
        Resolved resolved = outcome.resolved();

        long page = request.page() == null || request.page() < 1 ? 1 : request.page();
        long size = request.size() == null || request.size() < 1 ? 12 : Math.min(request.size(), MAX_PAGE_SIZE);
        PageResult<Product> result = productService.page(new ProductRequests.Query(
                resolved.keyword(), resolved.categoryId(), resolved.brand(),
                resolved.minPrice(), resolved.maxPrice(), resolved.sort(), page, size));

        return new NlSearchResponse(resolved, chips(resolved), outcome.source(), result);
    }

    private NlQueryParser.Outcome cachedParse(String query) {
        if (query.isEmpty()) return parser.parse(query);
        String key = CACHE_PREFIX + sha256(query);
        try {
            String cached = redisTemplate.opsForValue().get(key);
            if (cached != null) {
                CachedParse parse = objectMapper.readValue(cached, CachedParse.class);
                return new NlQueryParser.Outcome(parse.toResolved(), parse.source(), List.of());
            }
        } catch (DataAccessException exception) {
            // Redis 不可用：直接解析，不影响功能
        } catch (Exception exception) {
            log.warn("自然语言解析缓存读取失败，已忽略: {}", exception.getMessage());
        }

        NlQueryParser.Outcome outcome = parser.parse(query);
        try {
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(CachedParse.of(outcome)), cacheTtl);
        } catch (Exception exception) {
            log.warn("自然语言解析缓存写入失败，已忽略: {}", exception.getMessage());
        }
        return outcome;
    }

    private List<Chip> chips(Resolved resolved) {
        List<Chip> chips = new ArrayList<>();
        if (resolved.keyword() != null) chips.add(new Chip("keyword", "关键词：" + resolved.keyword(), resolved.keyword()));
        if (resolved.categoryId() != null) {
            String name = parser.catalog().categoryNames().getOrDefault(resolved.categoryId(), "分类 " + resolved.categoryId());
            chips.add(new Chip("categoryId", "分类：" + name, resolved.categoryId()));
        }
        if (resolved.brand() != null) chips.add(new Chip("brand", "品牌：" + resolved.brand(), resolved.brand()));
        if (resolved.minPrice() != null) chips.add(new Chip("minPrice", "¥" + plain(resolved.minPrice()) + " 起", resolved.minPrice()));
        if (resolved.maxPrice() != null) chips.add(new Chip("maxPrice", "¥" + plain(resolved.maxPrice()) + " 以内", resolved.maxPrice()));
        if (resolved.sort() != null) chips.add(new Chip("sort", sortLabel(resolved.sort()), resolved.sort()));
        return chips;
    }

    private static String sortLabel(String sort) {
        return switch (sort) {
            case "sales" -> "按销量优先";
            case "price_asc" -> "价格从低到高";
            case "price_desc" -> "价格从高到低";
            default -> "按最新上架";
        };
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) builder.append(String.format("%02x", b));
            return builder.toString();
        } catch (Exception exception) {
            return Integer.toHexString(text.hashCode());
        }
    }

    /** 缓存载荷：只存解析结果与来源，不存商品数据，避免缓存与商品变更不同步。 */
    public record CachedParse(String keyword, Long categoryId, String brand, String minPrice, String maxPrice,
                              String sort, String source) {

        static CachedParse of(NlQueryParser.Outcome outcome) {
            Resolved resolved = outcome.resolved();
            return new CachedParse(resolved.keyword(), resolved.categoryId(), resolved.brand(),
                    resolved.minPrice() == null ? null : resolved.minPrice().toPlainString(),
                    resolved.maxPrice() == null ? null : resolved.maxPrice().toPlainString(),
                    resolved.sort(), outcome.source());
        }

        Resolved toResolved() {
            return new Resolved(keyword, categoryId, brand,
                    minPrice == null ? null : new BigDecimal(minPrice),
                    maxPrice == null ? null : new BigDecimal(maxPrice), sort);
        }
    }
}

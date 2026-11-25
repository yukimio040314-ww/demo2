package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.mall.common.BusinessException;
import com.example.mall.common.PageResult;
import com.example.mall.entity.Product;
import com.example.mall.entity.ProductFootprint;
import com.example.mall.entity.User;
import com.example.mall.entity.UserBehavior;
import com.example.mall.mapper.ProductFootprintMapper;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.UserBehaviorMapper;
import com.example.mall.mapper.UserMapper;
import com.example.mall.vo.InterestViews;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 浏览足迹与个性化授权。
 *
 * <p>足迹是 `user_behavior` 的去重投影：同一商品只留一条，累加次数、刷新最近浏览时间，
 * 展示窗口 90 天、最多 100 条（超出部分在写入时裁掉）。原始行为记录与本表分开管理，
 * 删除足迹时同步删除对应 VIEW 行为，保证推荐不会引用用户已清除的数据。</p>
 */
@Service
public class FootprintService {
    public static final int WINDOW_DAYS = 90;
    public static final int MAX_ITEMS = 100;
    private static final int MAX_PAGE_SIZE = 50;
    private static final String VIEW = "VIEW";

    private final ProductFootprintMapper footprintMapper;
    private final ProductMapper productMapper;
    private final UserBehaviorMapper behaviorMapper;
    private final UserMapper userMapper;

    public FootprintService(ProductFootprintMapper footprintMapper, ProductMapper productMapper,
                            UserBehaviorMapper behaviorMapper, UserMapper userMapper) {
        this.footprintMapper = footprintMapper;
        this.productMapper = productMapper;
        this.behaviorMapper = behaviorMapper;
        this.userMapper = userMapper;
    }

    /** 记录一次浏览；未登录直接跳过，不阻断详情页响应。 */
    public void touch(Long userId, Long productId) {
        if (userId == null || productId == null) return;
        footprintMapper.touch(userId, productId);
        Long total = footprintMapper.selectCount(new LambdaQueryWrapper<ProductFootprint>()
                .eq(ProductFootprint::getUserId, userId));
        if (total != null && total > MAX_ITEMS) footprintMapper.trim(userId, MAX_ITEMS);
    }

    public PageResult<InterestViews.Footprint> page(Long userId, int page, int size) {
        Page<ProductFootprint> query = new Page<>(Math.max(1, page), Math.min(Math.max(1, size), MAX_PAGE_SIZE));
        Page<ProductFootprint> loaded = footprintMapper.selectPage(query, new LambdaQueryWrapper<ProductFootprint>()
                .eq(ProductFootprint::getUserId, userId)
                .ge(ProductFootprint::getLastViewedAt, LocalDateTime.now().minusDays(WINDOW_DAYS))
                .orderByDesc(ProductFootprint::getLastViewedAt)
                .orderByDesc(ProductFootprint::getId));
        Map<Long, Product> products = productsOf(loaded.getRecords().stream()
                .map(ProductFootprint::getProductId).toList());
        Page<InterestViews.Footprint> result = new Page<>(loaded.getCurrent(), loaded.getSize(), loaded.getTotal());
        result.setRecords(loaded.getRecords().stream()
                .map(item -> toView(item, products.get(item.getProductId())))
                .filter(Objects::nonNull)
                .toList());
        return PageResult.of(result);
    }

    /** 删除单条足迹，同时让对应的浏览行为退出推荐计算。 */
    @Transactional
    public void remove(Long userId, Long productId) {
        footprintMapper.delete(new LambdaQueryWrapper<ProductFootprint>()
                .eq(ProductFootprint::getUserId, userId)
                .eq(ProductFootprint::getProductId, productId));
        removeViewBehavior(userId, productId);
    }

    /** 清空足迹：投影与 VIEW 行为一起删，避免页面清空了推荐还在用旧数据。 */
    @Transactional
    public void clear(Long userId) {
        footprintMapper.delete(new LambdaQueryWrapper<ProductFootprint>()
                .eq(ProductFootprint::getUserId, userId));
        behaviorMapper.delete(new LambdaQueryWrapper<UserBehavior>()
                .eq(UserBehavior::getUserId, userId)
                .eq(UserBehavior::getBehaviorType, VIEW));
    }

    /** 推荐用的偏好商品 id（按最近浏览倒序，去重）。关闭个性化时返回空列表。 */
    public List<Long> preferredIds(Long userId, int limit) {
        if (userId == null || !personalizationEnabled(userId)) return List.of();
        return footprintMapper.selectList(new LambdaQueryWrapper<ProductFootprint>()
                        .eq(ProductFootprint::getUserId, userId)
                        .ge(ProductFootprint::getLastViewedAt, LocalDateTime.now().minusDays(WINDOW_DAYS))
                        .orderByDesc(ProductFootprint::getLastViewedAt)
                        .last("LIMIT " + Math.max(1, Math.min(limit, 50))))
                .stream().map(ProductFootprint::getProductId).distinct().toList();
    }

    public boolean personalizationEnabled(Long userId) {
        if (userId == null) return false;
        User user = userMapper.selectById(userId);
        // 老数据没有该列值时按开启处理，保持默认行为不变
        return user == null || user.getPersonalizationEnabled() == null || user.getPersonalizationEnabled() == 1;
    }

    public void setPersonalization(Long userId, boolean enabled) {
        if (userId == null) throw new BusinessException(401, "请先登录");
        userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .set(User::getPersonalizationEnabled, enabled ? 1 : 0));
    }

    private void removeViewBehavior(Long userId, Long productId) {
        behaviorMapper.delete(new LambdaQueryWrapper<UserBehavior>()
                .eq(UserBehavior::getUserId, userId)
                .eq(UserBehavior::getProductId, productId)
                .eq(UserBehavior::getBehaviorType, VIEW));
    }

    private InterestViews.Footprint toView(ProductFootprint item, Product product) {
        if (product == null) return null;
        boolean available = product.getStatus() != null && product.getStatus() == 1
                && product.getStock() != null && product.getStock() > 0;
        return new InterestViews.Footprint(product.getId(), product.getName(), product.getBrand(),
                product.getMainImage(), product.getPrice(), product.getStock(), available,
                item.getViewCount(), item.getLastViewedAt());
    }

    private Map<Long, Product> productsOf(List<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return productMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(Product::getId, product -> product));
    }
}

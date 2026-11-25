package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.mall.common.BusinessException;
import com.example.mall.common.PageResult;
import com.example.mall.entity.Product;
import com.example.mall.entity.ProductFavorite;
import com.example.mall.mapper.ProductFavoriteMapper;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.vo.InterestViews;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 商品收藏。
 *
 * <p>重复收藏靠 `(user_id, product_id)` 唯一键兜底，接口层面表现为幂等；取消同样可重复调用。
 * 商品下架后条目保留，只把 available 置为 false，避免用户的收藏凭空消失。</p>
 */
@Service
public class FavoriteService {
    private static final int MAX_PAGE_SIZE = 50;

    private final ProductFavoriteMapper favoriteMapper;
    private final ProductMapper productMapper;

    public FavoriteService(ProductFavoriteMapper favoriteMapper, ProductMapper productMapper) {
        this.favoriteMapper = favoriteMapper;
        this.productMapper = productMapper;
    }

    public void add(Long userId, Long productId) {
        if (userId == null) throw new BusinessException(401, "请先登录");
        if (productId == null) throw new BusinessException("商品不能为空");
        if (productMapper.selectById(productId) == null) throw new BusinessException(404, "商品不存在");
        favoriteMapper.addIfAbsent(userId, productId);
    }

    public void remove(Long userId, Long productId) {
        favoriteMapper.delete(new LambdaQueryWrapper<ProductFavorite>()
                .eq(ProductFavorite::getUserId, userId)
                .eq(ProductFavorite::getProductId, productId));
    }

    public boolean exists(Long userId, Long productId) {
        return productId != null && favoriteMapper.countOwned(userId, productId) > 0;
    }

    public long count(Long userId) {
        return favoriteMapper.selectCount(new LambdaQueryWrapper<ProductFavorite>()
                .eq(ProductFavorite::getUserId, userId));
    }

    public PageResult<InterestViews.Favorite> page(Long userId, int page, int size) {
        Page<ProductFavorite> query = new Page<>(Math.max(1, page), Math.min(Math.max(1, size), MAX_PAGE_SIZE));
        Page<ProductFavorite> loaded = favoriteMapper.selectPage(query, new LambdaQueryWrapper<ProductFavorite>()
                .eq(ProductFavorite::getUserId, userId)
                .orderByDesc(ProductFavorite::getId));
        Map<Long, Product> products = productsOf(loaded.getRecords().stream()
                .map(ProductFavorite::getProductId).toList());
        Page<InterestViews.Favorite> result = new Page<>(loaded.getCurrent(), loaded.getSize(), loaded.getTotal());
        result.setRecords(loaded.getRecords().stream()
                .map(favorite -> toView(favorite, products.get(favorite.getProductId())))
                .filter(Objects::nonNull)
                .toList());
        return PageResult.of(result);
    }

    private InterestViews.Favorite toView(ProductFavorite favorite, Product product) {
        if (product == null) return null;
        return new InterestViews.Favorite(product.getId(), product.getName(), product.getBrand(),
                product.getMainImage(), product.getPrice(), product.getStock(), available(product),
                favorite.getCreatedAt());
    }

    private boolean available(Product product) {
        return product.getStatus() != null && product.getStatus() == 1
                && product.getStock() != null && product.getStock() > 0;
    }

    private Map<Long, Product> productsOf(List<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return productMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(Product::getId, product -> product));
    }
}

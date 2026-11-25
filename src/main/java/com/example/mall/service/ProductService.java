package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.mall.common.BusinessException;
import com.example.mall.common.PageResult;
import com.example.mall.dto.ProductRequests;
import com.example.mall.entity.Product;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.ProductReviewMapper;
import com.example.mall.security.UserContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ProductService {
    private final ProductMapper productMapper;
    private final ProductCacheService productCacheService;
    private final ProductReviewMapper reviewMapper;
    private final StockService stockService;
    public ProductService(ProductMapper productMapper, ProductCacheService productCacheService, ProductReviewMapper reviewMapper, StockService stockService) { this.productMapper = productMapper; this.productCacheService = productCacheService; this.reviewMapper = reviewMapper; this.stockService = stockService; }
    public PageResult<Product> page(ProductRequests.Query query) {
        long page = query.page() < 1 ? 1 : query.page(); long size = query.size() < 1 ? 10 : Math.min(query.size(), 100);
        LambdaQueryWrapper<Product> wrapper = new LambdaQueryWrapper<Product>().select(Product::getId, Product::getSellerId, Product::getCategoryId, Product::getName, Product::getBrand, Product::getMainImage, Product::getPrice, Product::getStock, Product::getSales, Product::getStatus, Product::getCreatedAt).eq(Product::getStatus, 1);
        wrapper.like(query.keyword() != null && !query.keyword().isBlank(), Product::getName, query.keyword()).eq(query.categoryId() != null, Product::getCategoryId, query.categoryId()).eq(query.brand() != null && !query.brand().isBlank(), Product::getBrand, query.brand()).ge(query.minPrice() != null, Product::getPrice, query.minPrice()).le(query.maxPrice() != null, Product::getPrice, query.maxPrice());
        if ("price_asc".equals(query.sort())) wrapper.orderByAsc(Product::getPrice); else if ("price_desc".equals(query.sort())) wrapper.orderByDesc(Product::getPrice); else if ("sales".equals(query.sort())) wrapper.orderByDesc(Product::getSales); else wrapper.orderByDesc(Product::getCreatedAt);
        PageResult<Product> result = PageResult.of(productMapper.selectPage(new Page<>(page, size), wrapper));
        fillRating(result.getRecords());
        return result;
    }
    public Product detail(Long id) { Product product = productCacheService.getOrLoad(id, () -> { Product loaded = productMapper.selectById(id); return loaded != null && loaded.getStatus() != null && loaded.getStatus() == 1 ? loaded : null; }); if (product == null) throw new BusinessException(404, "商品不存在或已下架"); fillRating(List.of(product)); return product; }

    /** 批量填充口碑，避免商品列表逐个商品查一次评分（N+1）。缓存里的商品本体不含统计，返回前覆盖即可。 */
    private void fillRating(List<Product> products) {
        if (products.isEmpty()) return;
        Map<Long, ProductReviewMapper.ProductRating> stats = reviewMapper.ratingOf(products.stream().map(Product::getId).toList())
                .stream().collect(Collectors.toMap(ProductReviewMapper.ProductRating::getProductId, Function.identity()));
        for (Product product : products) {
            ProductReviewMapper.ProductRating stat = stats.get(product.getId());
            product.setRating(stat == null ? null : stat.getAverage().setScale(1, RoundingMode.HALF_UP));
            product.setReviewCount(stat == null ? 0L : stat.getTotal());
        }
    }
    public PageResult<Product> sellerProducts(Long sellerId, int page, int size) {
        LambdaQueryWrapper<Product> wrapper = new LambdaQueryWrapper<Product>()
                .eq(Product::getSellerId, sellerId)
                .orderByDesc(Product::getId);
        return PageResult.of(productMapper.selectPage(new Page<>(Math.max(1, page), Math.min(Math.max(1, size), 100)), wrapper));
    }
    public Product sellerProduct(Long sellerId, Long id) { Product product = productMapper.selectById(id); if (product == null) throw new BusinessException(404, "商品不存在"); if (!sellerId.equals(product.getSellerId())) throw new BusinessException(403, "无权操作该商品"); return product; }
    /**
     * 保存商品。库存只经 {@link StockService} 写入，这里不在商品表上重复写一次；
     * 事务保证"商品行 + 库存行"要么都成功，要么都撤回。
     */
    @Transactional
    public Product save(Long sellerId, Long id, ProductRequests.Save request) {
        Product product = id == null ? null : productMapper.selectById(id);
        if (id != null && product == null) throw new BusinessException(404, "商品不存在");
        if (id != null && !sellerId.equals(product.getSellerId())) throw new BusinessException(403, "无权操作该商品");
        if (product == null) {
            product = new Product();
            product.setSellerId(sellerId);
            product.setStatus(0);
            product.setSales(0);
            product.setVersion(0);
        }
        product.setName(request.name());
        product.setCategoryId(request.categoryId());
        product.setBrand(request.brand());
        product.setDescription(request.description());
        product.setMainImage(request.mainImage());
        product.setPrice(request.price());
        if (product.getId() == null) productMapper.insert(product); else productMapper.updateById(product);
        stockService.setStock(product.getId(), request.stock());
        productCacheService.addToBloom(product.getId());
        // 库存权威值已落在 product_stock，这里只回填响应对象，避免前端拿到的库存是插入时的默认 0
        product.setStock(request.stock());
        return product;
    }
    public void changeStatus(Long sellerId, Long id, int status) { if (status != 0 && status != 1) throw new BusinessException("商品状态无效"); Product product = productMapper.selectById(id); if (product == null) throw new BusinessException(404, "商品不存在"); if (!sellerId.equals(product.getSellerId())) throw new BusinessException(403, "无权操作该商品"); productMapper.update(null, new LambdaUpdateWrapper<Product>().eq(Product::getId, id).set(Product::getStatus, status)); productCacheService.evict(id); }
    /**
     * 删除商品走软删除：商品行保留，历史订单与经营分析仍能 JOIN 到它，报表不会随运营动作蒸发数据。
     * 库存行一并保留，避免历史销量口径断档；商品已不可查询，留着也不影响下单。
     */
    public void delete(Long sellerId, Long id) {
        Product product = productMapper.selectById(id);
        if (product == null || !sellerId.equals(product.getSellerId())) throw new BusinessException(403, "无权操作该商品");
        productMapper.deleteById(id);
        productCacheService.evict(id);
    }

    public void warmUpDetails() { List<Product> products = productMapper.selectList(new LambdaQueryWrapper<Product>().eq(Product::getStatus, 1)); productCacheService.initializeBloomFilter(products); products.forEach(productCacheService::warmUp); }
}

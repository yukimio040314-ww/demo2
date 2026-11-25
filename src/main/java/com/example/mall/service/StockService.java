package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.entity.ProductStock;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.ProductStockMapper;
import org.springframework.stereotype.Service;

/**
 * 库存的唯一入口。
 *
 * <p>权威数据在 product_stock，扣减靠 {@code WHERE stock >= 数量} 的条件更新保证不超卖，
 * 不依赖先查后扣，也不依赖版本号重试。product.stock / product.sales 是读模型，
 * 由 {@link #project(Long)} 在同一事务内同步，因此没有展示滞后。
 *
 * <p>拆库时只需把 {@code project} 换成发事件 + 消费端更新投影，调用方一行不用改。
 */
@Service
public class StockService {
    private final ProductStockMapper stockMapper;
    private final ProductMapper productMapper;
    private final ProductCacheService productCacheService;

    public StockService(ProductStockMapper stockMapper, ProductMapper productMapper,
                        ProductCacheService productCacheService) {
        this.stockMapper = stockMapper;
        this.productMapper = productMapper;
        this.productCacheService = productCacheService;
    }

    public void deduct(Long productId, String productName, int quantity) {
        if (stockMapper.deduct(productId, quantity) == 1) {
            project(productId);
            return;
        }
        Integer left = stockMapper.lockStock(productId);
        if (left == null) throw new BusinessException(productName + "暂无库存记录，请稍后重试");
        throw new BusinessException(productName + "库存不足，仅剩 " + left + " 件");
    }

    public void replenish(Long productId, int quantity) {
        if (stockMapper.replenish(productId, quantity) == 1) project(productId);
    }

    /** 支付成功累加销量：库存表、商品投影、详情页缓存一起刷新。 */
    public void addSalesByOrder(Long orderId) {
        if (stockMapper.addSalesByOrder(orderId) == 0) return;
        productMapper.syncStockByOrder(orderId);
        for (Long productId : stockMapper.productIdsOfOrder(orderId)) productCacheService.evict(productId);
    }

    /** 卖家保存商品：库存以绝对数量写入，新建商品同时补一行库存记录。 */
    public void setStock(Long productId, int stock) {
        stockMapper.upsertStock(productId, stock);
        project(productId);
    }

    public Integer stockOf(Long productId) {
        ProductStock row = stockMapper.selectById(productId);
        return row == null ? null : row.getStock();
    }

    /**
     * 把库存值同步到 product 读模型。同库阶段同事务执行，回滚时投影一起回滚，
     * 所以商品列表/详情看到的库存与权威值永远一致。
     */
    private void project(Long productId) {
        productMapper.syncStockFromInventory(productId);
        productCacheService.evict(productId);
    }
}

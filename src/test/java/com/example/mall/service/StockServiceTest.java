package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.entity.ProductStock;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.ProductStockMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 库存扣减是防超卖的唯一关口，这里只验证"谁决定成败"和"投影是否跟上"。 */
class StockServiceTest {
    private ProductStockMapper stockMapper;
    private ProductMapper productMapper;
    private ProductCacheService cache;
    private StockService service;

    @BeforeEach
    void setUp() {
        stockMapper = Mockito.mock(ProductStockMapper.class);
        productMapper = Mockito.mock(ProductMapper.class);
        cache = Mockito.mock(ProductCacheService.class);
        service = new StockService(stockMapper, productMapper, cache);
    }

    @Test
    void deductsAndProjectsWhenStockIsEnough() {
        Mockito.when(stockMapper.deduct(1L, 2)).thenReturn(1);

        service.deduct(1L, "降噪耳机", 2);

        Mockito.verify(productMapper).syncStockFromInventory(1L);
        Mockito.verify(cache).evict(1L);
    }

    @Test
    void rejectsWhenConditionalUpdateAffectsNoRow() {
        Mockito.when(stockMapper.deduct(1L, 5)).thenReturn(0);
        Mockito.when(stockMapper.lockStock(1L)).thenReturn(3);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.deduct(1L, "降噪耳机", 5));

        assertTrue(error.getMessage().contains("库存不足"), error.getMessage());
        assertTrue(error.getMessage().contains("3"), error.getMessage());
        Mockito.verify(productMapper, Mockito.never()).syncStockFromInventory(Mockito.anyLong());
    }

    @Test
    void reportsMissingStockRowSeparately() {
        Mockito.when(stockMapper.deduct(9L, 1)).thenReturn(0);
        Mockito.when(stockMapper.lockStock(9L)).thenReturn(null);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.deduct(9L, "已删除商品", 1));

        assertTrue(error.getMessage().contains("暂无库存记录"), error.getMessage());
    }

    @Test
    void replenishSkipsProjectionWhenNothingUpdated() {
        Mockito.when(stockMapper.replenish(1L, 2)).thenReturn(0);

        service.replenish(1L, 2);

        Mockito.verify(productMapper, Mockito.never()).syncStockFromInventory(Mockito.anyLong());
        Mockito.verify(cache, Mockito.never()).evict(Mockito.anyLong());
    }

    @Test
    void addSalesProjectsWholeOrder() {
        Mockito.when(stockMapper.addSalesByOrder(7L)).thenReturn(2);
        Mockito.when(stockMapper.productIdsOfOrder(7L)).thenReturn(List.of(1L, 2L));

        service.addSalesByOrder(7L);

        Mockito.verify(productMapper).syncStockByOrder(7L);
        Mockito.verify(cache).evict(1L);
        Mockito.verify(cache).evict(2L);
    }

    @Test
    void addSalesDoesNothingForOrderWithoutItems() {
        Mockito.when(stockMapper.addSalesByOrder(8L)).thenReturn(0);

        service.addSalesByOrder(8L);

        Mockito.verify(productMapper, Mockito.never()).syncStockByOrder(Mockito.anyLong());
    }

    @Test
    void setStockWritesAuthoritativeRowThenProjects() {
        Mockito.when(stockMapper.upsertStock(1L, 20)).thenReturn(1);

        service.setStock(1L, 20);

        Mockito.verify(stockMapper).upsertStock(1L, 20);
        Mockito.verify(productMapper).syncStockFromInventory(1L);
    }

    @Test
    void stockOfReturnsNullWhenProductHasNoInventoryRow() {
        Mockito.when(stockMapper.selectById(5L)).thenReturn(null);
        assertNull(service.stockOf(5L));

        ProductStock row = new ProductStock();
        row.setProductId(6L);
        row.setStock(8);
        Mockito.when(stockMapper.selectById(6L)).thenReturn(row);
        assertEquals(Integer.valueOf(8), service.stockOf(6L));
    }
}

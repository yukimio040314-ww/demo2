package com.example.mall.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.mall.common.BusinessException;
import com.example.mall.common.PageResult;
import com.example.mall.entity.Product;
import com.example.mall.entity.ProductFavorite;
import com.example.mall.mapper.ProductFavoriteMapper;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.vo.InterestViews;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;

/** B03 收藏：幂等、归属隔离、下架条目保留但标记不可购买。 */
class FavoriteServiceTest {
    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), ProductFavorite.class);
    }

    private final Map<String, LocalDateTime> rows = new LinkedHashMap<>();
    private ProductFavoriteMapper favoriteMapper;
    private ProductMapper productMapper;
    private FavoriteService service;

    @BeforeEach
    void setUp() {
        favoriteMapper = Mockito.mock(ProductFavoriteMapper.class);
        productMapper = Mockito.mock(ProductMapper.class);

        Mockito.when(favoriteMapper.addIfAbsent(anyLong(), anyLong())).thenAnswer(call -> {
            String key = call.getArgument(0) + ":" + call.getArgument(1);
            return rows.putIfAbsent(key, LocalDateTime.now()) == null ? 1 : 0;
        });
        Mockito.when(favoriteMapper.countOwned(anyLong(), anyLong())).thenAnswer(call ->
                rows.containsKey(call.getArgument(0) + ":" + call.getArgument(1)) ? 1 : 0);
        Mockito.when(favoriteMapper.selectCount(any())).thenAnswer(call -> (long) rows.size());
        Mockito.when(favoriteMapper.delete(any())).thenAnswer(call -> {
            int removed = rows.size();
            rows.clear();
            return removed;
        });

        service = new FavoriteService(favoriteMapper, productMapper);
    }

    private Product product(long id, int status, int stock) {
        Product product = new Product();
        product.setId(id);
        product.setName("降噪耳机");
        product.setBrand("Quiet");
        product.setPrice(new BigDecimal("299.00"));
        product.setStock(stock);
        product.setStatus(status);
        return product;
    }

    @Test
    void repeatedFavoriteKeepsOneRow() {
        Mockito.when(productMapper.selectById(1L)).thenReturn(product(1L, 1, 10));
        service.add(7L, 1L);
        service.add(7L, 1L);
        assertEquals(1, service.count(7L));
        assertTrue(service.exists(7L, 1L));
    }

    @Test
    void favoriteOfMissingProductIsRejected() {
        assertEquals(404, assertThrows(BusinessException.class, () -> service.add(7L, 99L)).getCode());
    }

    @Test
    void cancelIsRepeatable() {
        Mockito.when(productMapper.selectById(1L)).thenReturn(product(1L, 1, 10));
        service.add(7L, 1L);
        service.remove(7L, 1L);
        service.remove(7L, 1L);
        assertFalse(service.exists(7L, 1L));
    }

    @Test
    void favoriteIsScopedToItsOwner() {
        Mockito.when(productMapper.selectById(1L)).thenReturn(product(1L, 1, 10));
        service.add(7L, 1L);
        // 他人既看不到，也不能用自己的查询命中别人的收藏
        assertFalse(service.exists(8L, 1L));
    }

    @Test
    void offShelfItemStaysButIsNotPurchasable() {
        Product offShelf = product(1L, 0, 10);
        Mockito.when(productMapper.selectById(1L)).thenReturn(offShelf);
        service.add(7L, 1L);

        Page<ProductFavorite> loaded = new Page<>(1, 20, 1);
        ProductFavorite favorite = new ProductFavorite();
        favorite.setProductId(1L);
        favorite.setUserId(7L);
        favorite.setCreatedAt(LocalDateTime.now());
        loaded.setRecords(List.of(favorite));
        Mockito.when(favoriteMapper.selectPage(any(), any())).thenReturn(loaded);
        Mockito.when(productMapper.selectBatchIds(anyList())).thenReturn(List.of(offShelf));

        PageResult<InterestViews.Favorite> page = service.page(7L, 1, 20);
        assertEquals(1, page.getRecords().size());
        assertFalse(page.getRecords().get(0).available());
        assertEquals(0, page.getRecords().get(0).price().compareTo(new BigDecimal("299.00")));
    }
}

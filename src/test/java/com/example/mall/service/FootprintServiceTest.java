package com.example.mall.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.mall.common.BusinessException;
import com.example.mall.entity.Product;
import com.example.mall.entity.ProductFootprint;
import com.example.mall.entity.User;
import com.example.mall.entity.UserBehavior;
import com.example.mall.mapper.ProductFootprintMapper;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.UserBehaviorMapper;
import com.example.mall.mapper.UserMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;

/** B03 足迹：去重投影、清空后不再参与推荐、个性化开关与超限裁剪。 */
class FootprintServiceTest {
    @BeforeAll
    static void initTableInfo() {
        for (Class<?> type : List.of(ProductFootprint.class, UserBehavior.class, User.class)) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), type);
        }
    }

    private ProductFootprintMapper footprintMapper;
    private ProductMapper productMapper;
    private UserBehaviorMapper behaviorMapper;
    private UserMapper userMapper;
    private FootprintService service;

    @BeforeEach
    void setUp() {
        footprintMapper = Mockito.mock(ProductFootprintMapper.class);
        productMapper = Mockito.mock(ProductMapper.class);
        behaviorMapper = Mockito.mock(UserBehaviorMapper.class);
        userMapper = Mockito.mock(UserMapper.class);
        Mockito.when(footprintMapper.selectCount(any())).thenReturn(3L);
        service = new FootprintService(footprintMapper, productMapper, behaviorMapper, userMapper);
    }

    private User user(boolean enabled) {
        User user = new User();
        user.setId(7L);
        user.setPersonalizationEnabled(enabled ? 1 : 0);
        return user;
    }

    @Test
    void touchIsSkippedForAnonymousVisitor() {
        service.touch(null, 1L);
        Mockito.verify(footprintMapper, Mockito.never()).touch(anyLong(), anyLong());
    }

    @Test
    void touchTrimsWhenAboveLimit() {
        Mockito.when(footprintMapper.selectCount(any())).thenReturn((long) FootprintService.MAX_ITEMS + 1);
        service.touch(7L, 1L);
        Mockito.verify(footprintMapper).trim(7L, FootprintService.MAX_ITEMS);
    }

    @Test
    void preferenceIsReadFromFootprint() {
        Mockito.when(userMapper.selectById(7L)).thenReturn(user(true));
        ProductFootprint item = new ProductFootprint();
        item.setProductId(5L);
        item.setLastViewedAt(LocalDateTime.now());
        Mockito.when(footprintMapper.selectList(any())).thenReturn(List.of(item));
        assertEquals(List.of(5L), service.preferredIds(7L, 20));
    }

    @Test
    void disabledPersonalizationYieldsNoPreference() {
        Mockito.when(userMapper.selectById(7L)).thenReturn(user(false));
        assertTrue(service.preferredIds(7L, 20).isEmpty());
        // 关闭后连足迹表都不查，推荐直接走热门榜
        Mockito.verify(footprintMapper, Mockito.never()).selectList(any());
    }

    @Test
    void clearRemovesProjectionAndViewBehavior() {
        service.clear(7L);
        Mockito.verify(footprintMapper).delete(any());
        Mockito.verify(behaviorMapper).delete(any());
    }

    @Test
    void removingOneFootprintAlsoDropsItsBehavior() {
        service.remove(7L, 3L);
        Mockito.verify(footprintMapper).delete(any());
        Mockito.verify(behaviorMapper).delete(any());
    }

    @Test
    void pageMarksSoldOutItemUnavailable() {
        ProductFootprint item = new ProductFootprint();
        item.setProductId(5L);
        item.setViewCount(4);
        item.setLastViewedAt(LocalDateTime.now());
        Page<ProductFootprint> loaded = new Page<>(1, 20, 1);
        loaded.setRecords(List.of(item));
        Mockito.when(footprintMapper.selectPage(any(), any())).thenReturn(loaded);

        Product soldOut = new Product();
        soldOut.setId(5L);
        soldOut.setName("降噪耳机");
        soldOut.setPrice(new BigDecimal("299.00"));
        soldOut.setStock(0);
        soldOut.setStatus(1);
        Mockito.when(productMapper.selectBatchIds(any())).thenReturn(new ArrayList<>(List.of(soldOut)));

        var page = service.page(7L, 1, 20);
        assertEquals(1, page.getRecords().size());
        assertFalse(page.getRecords().get(0).available());
        assertEquals(4, page.getRecords().get(0).viewCount());
    }

    @Test
    void personalizationSwitchesPersistToUser() {
        service.setPersonalization(7L, false);
        Mockito.verify(userMapper).update(eq(null), any());
        assertEquals(401, assertThrows(BusinessException.class, () -> service.setPersonalization(null, true)).getCode());
    }
}

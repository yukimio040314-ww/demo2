package com.example.mall.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.example.mall.common.BusinessException;
import com.example.mall.dto.ShopRequests;
import com.example.mall.entity.Shop;
import com.example.mall.entity.User;
import com.example.mall.mapper.ShopMapper;
import com.example.mall.mapper.UserMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;

/** 开店申请与审核：状态只能从待审核流转，通过时角色必须真的升上去。 */
class ShopServiceTest {
    private ShopMapper shopMapper;
    private UserMapper userMapper;
    private ShopService service;

    @BeforeEach
    void setUp() {
        // LambdaQueryWrapper 需要实体元数据，纯单元测试没有 MyBatis 上下文
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Shop.class);
        shopMapper = Mockito.mock(ShopMapper.class);
        userMapper = Mockito.mock(UserMapper.class);
        service = new ShopService(shopMapper, userMapper, Mockito.mock(AuditService.class));
    }

    @Test
    void buyerFirstApplicationCreatesPendingRecord() {
        Mockito.when(userMapper.selectById(7L)).thenReturn(user(7L, "BUYER"));

        service.apply(7L, new ShopRequests.Apply(" 声谷数码 ", "  "));

        ArgumentCaptor<Shop> captor = ArgumentCaptor.forClass(Shop.class);
        Mockito.verify(shopMapper).insert(captor.capture());
        Shop saved = captor.getValue();
        assertEquals("声谷数码", saved.getName());
        assertNull(saved.getDescription());
        assertEquals("PENDING", saved.getStatus());
        assertEquals(7L, saved.getSellerId());
    }

    @Test
    void sellerCannotApplyAgain() {
        Mockito.when(userMapper.selectById(7L)).thenReturn(user(7L, "SELLER"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.apply(7L, new ShopRequests.Apply("重复开店", null)));
        assertEquals("当前身份无需申请开店", exception.getMessage());
        Mockito.verify(shopMapper, Mockito.never()).insert(any(Shop.class));
    }

    @Test
    void pendingApplicationBlocksDuplicateSubmit() {
        Mockito.when(userMapper.selectById(7L)).thenReturn(user(7L, "BUYER"));
        Mockito.when(shopMapper.selectOne(any())).thenReturn(shop(1L, 7L, "PENDING"));

        assertThrows(BusinessException.class, () -> service.apply(7L, new ShopRequests.Apply("再来一次", null)));
        Mockito.verify(shopMapper, Mockito.never()).insert(any(Shop.class));
    }

    @Test
    void rejectedApplicationIsReopenedInsteadOfInserted() {
        Mockito.when(userMapper.selectById(7L)).thenReturn(user(7L, "BUYER"));
        Mockito.when(shopMapper.selectOne(any())).thenReturn(shop(1L, 7L, "REJECTED"));

        service.apply(7L, new ShopRequests.Apply("改名再来", "简介"));

        Mockito.verify(shopMapper).reopen(1L, "改名再来", "简介");
        Mockito.verify(shopMapper, Mockito.never()).insert(any(Shop.class));
    }

    @Test
    void approvingShopPromotesBuyerToSeller() {
        Mockito.when(shopMapper.selectById(1L)).thenReturn(shop(1L, 7L, "PENDING"));
        Mockito.when(shopMapper.auditIfPending(1L, "ACTIVE", "资料齐全", 9L)).thenReturn(1);
        Mockito.when(userMapper.update(isNull(), any())).thenReturn(1);

        service.audit(9L, 1L, true, "资料齐全");

        Mockito.verify(userMapper).update(isNull(), any());
    }

    @Test
    void approvingFailsWhenApplicantIsNoLongerBuyer() {
        Mockito.when(shopMapper.selectById(1L)).thenReturn(shop(1L, 7L, "PENDING"));
        Mockito.when(shopMapper.auditIfPending(1L, "ACTIVE", "", 9L)).thenReturn(1);
        Mockito.when(userMapper.update(isNull(), any())).thenReturn(0);

        // 角色已被改动时整笔回滚，不会留下"店铺已开通但账号不是商家"的中间态
        assertThrows(BusinessException.class, () -> service.audit(9L, 1L, true, ""));
    }

    @Test
    void rejectingShopDoesNotTouchRole() {
        Mockito.when(shopMapper.selectById(1L)).thenReturn(shop(1L, 7L, "PENDING"));
        Mockito.when(shopMapper.auditIfPending(1L, "REJECTED", "资料不全", 9L)).thenReturn(1);

        service.audit(9L, 1L, false, "资料不全");

        Mockito.verify(userMapper, Mockito.never()).update(isNull(), any());
    }

    @Test
    void repeatAuditIsRejected() {
        Mockito.when(shopMapper.selectById(1L)).thenReturn(shop(1L, 7L, "PENDING"));
        Mockito.when(shopMapper.auditIfPending(any(), any(), any(), any())).thenReturn(0);

        assertThrows(BusinessException.class, () -> service.audit(9L, 1L, true, ""));
        Mockito.verify(userMapper, Mockito.never()).update(isNull(), any());
    }

    private User user(Long id, String role) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        return user;
    }

    private Shop shop(Long id, Long sellerId, String status) {
        Shop shop = new Shop();
        shop.setId(id);
        shop.setSellerId(sellerId);
        shop.setName("声谷数码");
        shop.setStatus(status);
        return shop;
    }
}

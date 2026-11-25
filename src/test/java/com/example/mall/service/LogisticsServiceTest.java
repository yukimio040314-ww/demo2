package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.LogisticsMapper;
import com.example.mall.mapper.TradeOrderMapper;
import com.example.mall.vo.LogisticsView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 物流只写真实节点：发货生成单号、未发货查询返回 null、非本人不可见。 */
class LogisticsServiceTest {
    private LogisticsMapper logisticsMapper;
    private TradeOrderMapper orderMapper;
    private LogisticsService service;

    @BeforeEach
    void setUp() {
        logisticsMapper = Mockito.mock(LogisticsMapper.class);
        orderMapper = Mockito.mock(TradeOrderMapper.class);
        service = new LogisticsService(logisticsMapper, orderMapper);
    }

    @Test
    void shipGeneratesDemoTrackingNumberWhenMissing() {
        LogisticsView view = service.ship(order(7L), null, "  ");

        assertEquals("顺丰速运", view.carrier());
        assertEquals("SF20261125001", view.trackingNo());
        assertEquals("SHIPPED", view.status());
        Mockito.verify(logisticsMapper).upsertShipped("20261125001", 100L, 7L, "顺丰速运", "SF20261125001");
    }

    @Test
    void shipKeepsProvidedCarrierAndNumber() {
        LogisticsView view = service.ship(order(7L), " 京东物流 ", "JD123456");

        assertEquals("京东物流", view.carrier());
        assertEquals("JD123456", view.trackingNo());
        Mockito.verify(logisticsMapper).upsertShipped("20261125001", 100L, 7L, "京东物流", "JD123456");
    }

    @Test
    void viewReturnsNullBeforeShipping() {
        Mockito.when(orderMapper.selectById(100L)).thenReturn(order(7L));

        assertNull(service.view(7L, 100L));
    }

    @Test
    void viewRejectsOtherUser() {
        Mockito.when(orderMapper.selectById(100L)).thenReturn(order(7L));

        BusinessException exception = assertThrows(BusinessException.class, () -> service.view(8L, 100L));
        assertEquals(403, exception.getCode());
    }

    @Test
    void viewRejectsMissingOrder() {
        BusinessException exception = assertThrows(BusinessException.class, () -> service.view(7L, 100L));
        assertEquals(404, exception.getCode());
    }

    @Test
    void deliverMarksShippedOrderAsDelivered() {
        service.deliver(100L);

        Mockito.verify(logisticsMapper).markDelivered(100L);
    }

    private TradeOrder order(Long userId) {
        TradeOrder order = new TradeOrder();
        order.setId(100L);
        order.setOrderNo("20261125001");
        order.setUserId(userId);
        return order;
    }
}

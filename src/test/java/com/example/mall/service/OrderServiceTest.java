package com.example.mall.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.mall.common.PageResult;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.TradeOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;

/** 订单分页与页签计数：只验证分页参数收敛和汇总口径，SQL 本身由联调脚本覆盖。 */
class OrderServiceTest {
    private TradeOrderMapper orderMapper;
    private OrderService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        orderMapper = Mockito.mock(TradeOrderMapper.class);
        ObjectProvider<OrderTransactionPublisher> publisher = Mockito.mock(ObjectProvider.class);
        Mockito.when(publisher.getIfAvailable()).thenReturn(null);
        service = new OrderService(orderMapper, null, null, null, null, null, null, publisher, null, null, null);
    }

    @Test
    void statusCountsPutsAllAsSum() {
        Mockito.when(orderMapper.countByStatus(7L)).thenReturn(List.of(row("PAID", 2), row("CANCELLED", 3)));

        Map<String, Long> counts = service.statusCounts(7L);

        assertEquals(2L, counts.get("PAID"));
        assertEquals(3L, counts.get("CANCELLED"));
        assertEquals(5L, counts.get("ALL"));
    }

    @Test
    void statusCountsReturnsZeroWhenNoOrders() {
        Mockito.when(orderMapper.countByStatus(8L)).thenReturn(List.of());

        assertEquals(0L, service.statusCounts(8L).get("ALL"));
    }

    @Test
    void pageClampsInvalidParameters() {
        Mockito.when(orderMapper.selectPage(any(), any())).thenAnswer(invocation -> {
            Page<TradeOrder> requested = invocation.getArgument(0);
            requested.setRecords(List.of());
            return requested;
        });

        PageResult<TradeOrder> result = service.page(1L, 0, 999, "PAID");

        assertEquals(1L, result.getPage());
        assertEquals(50L, result.getSize());
    }

    private static TradeOrderMapper.StatusCount row(String status, long total) {
        TradeOrderMapper.StatusCount row = new TradeOrderMapper.StatusCount();
        row.setStatus(status);
        row.setTotal(total);
        return row;
    }
}

package com.example.mall.service;

import com.example.mall.entity.AfterSale;
import com.example.mall.entity.RefundRecord;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.RefundRecordMapper;
import com.example.mall.mapper.StatsMapper;
import com.example.mall.mapper.TradeOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

class RefundServiceTest {
    private RefundRecordMapper refundMapper;
    private StatsMapper statsMapper;
    private TradeOrderMapper orderMapper;
    private RefundService service;

    @BeforeEach
    void setUp() {
        refundMapper = Mockito.mock(RefundRecordMapper.class);
        statsMapper = Mockito.mock(StatsMapper.class);
        orderMapper = Mockito.mock(TradeOrderMapper.class);
        service = new RefundService(refundMapper, statsMapper, orderMapper);
        Mockito.when(statsMapper.sellerIdOfOrder(100L)).thenReturn(9L);
        Mockito.when(refundMapper.insertIgnore(any())).thenReturn(1);
    }

    @Test
    void recordsRefundWithOrderAndSellerSnapshot() {
        assertTrue(service.record(afterSale("REFUND", "88.00"), order()));

        ArgumentCaptor<RefundRecord> captor = ArgumentCaptor.forClass(RefundRecord.class);
        Mockito.verify(refundMapper).insertIgnore(captor.capture());
        RefundRecord record = captor.getValue();
        assertEquals("AS-1", record.getAfterSaleNo());
        assertEquals("O-1", record.getOrderNo());
        assertEquals(9L, record.getSellerId());
        assertEquals(new BigDecimal("88.00"), record.getAmount());
        assertTrue(record.getRefundNo().startsWith("RF"));
        // 流水写成后订单要能看出已退金额，否则订单列表仍显示"已支付"
        Mockito.verify(orderMapper).applyRefund(100L, new BigDecimal("88.00"));
    }

    @Test
    void exchangeDoesNotProduceMoneyRecord() {
        assertFalse(service.record(afterSale("EXCHANGE", "0.00"), order()));
        Mockito.verify(refundMapper, Mockito.never()).insertIgnore(any());
    }

    @Test
    void duplicateAuditDoesNotWriteSecondRecord() {
        Mockito.when(refundMapper.insertIgnore(any())).thenReturn(0);
        assertFalse(service.record(afterSale("RETURN", "88.00"), order()));
        // 幂等：重复审核既不再记流水，也不再重复累加订单已退金额
        Mockito.verify(orderMapper, Mockito.never()).applyRefund(any(), any());
    }

    @Test
    void zeroAmountRefundIsIgnored() {
        assertFalse(service.record(afterSale("REFUND", "0.00"), order()));
        Mockito.verify(refundMapper, Mockito.never()).insertIgnore(any());
    }

    private AfterSale afterSale(String type, String amount) {
        AfterSale item = new AfterSale();
        item.setId(1L);
        item.setAfterSaleNo("AS-1");
        item.setOrderId(100L);
        item.setUserId(7L);
        item.setType(type);
        item.setAmount(new BigDecimal(amount));
        item.setStatus("APPROVED");
        return item;
    }

    private TradeOrder order() {
        TradeOrder tradeOrder = new TradeOrder();
        tradeOrder.setId(100L);
        tradeOrder.setOrderNo("O-1");
        tradeOrder.setUserId(7L);
        tradeOrder.setTotalAmount(new BigDecimal("299.00"));
        return tradeOrder;
    }
}

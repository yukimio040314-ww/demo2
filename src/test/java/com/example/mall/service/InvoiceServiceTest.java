package com.example.mall.service;

import com.example.mall.common.BusinessException;
import com.example.mall.dto.InvoiceRequests;
import com.example.mall.entity.Invoice;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.AfterSaleMapper;
import com.example.mall.mapper.InvoiceMapper;
import com.example.mall.mapper.TradeOrderMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.example.mall.entity.AfterSale;
import com.example.mall.entity.TradeOrder;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;

class InvoiceServiceTest {
    private InvoiceMapper invoiceMapper;
    private TradeOrderMapper orderMapper;
    private AfterSaleMapper afterSaleMapper;
    private AuditService auditService;
    private InvoiceService service;

    @BeforeAll
    static void initTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        for (Class<?> type : new Class<?>[]{Invoice.class, TradeOrder.class, AfterSale.class}) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(configuration, ""), type);
        }
    }

    @BeforeEach
    void setUp() {
        invoiceMapper = Mockito.mock(InvoiceMapper.class);
        orderMapper = Mockito.mock(TradeOrderMapper.class);
        afterSaleMapper = Mockito.mock(AfterSaleMapper.class);
        auditService = Mockito.mock(AuditService.class);
        service = new InvoiceService(invoiceMapper, orderMapper, afterSaleMapper, auditService);
        AtomicLong seq = new AtomicLong();
        Mockito.doAnswer(invocation -> {
            Invoice invoice = invocation.getArgument(0);
            invoice.setId(seq.incrementAndGet());
            return 1;
        }).when(invoiceMapper).insert(any(Invoice.class));
    }

    private static TradeOrder order(String status) {
        TradeOrder order = new TradeOrder();
        order.setId(100L);
        order.setOrderNo("O100");
        order.setUserId(7L);
        order.setStatus(status);
        order.setTotalAmount(new BigDecimal("899.00"));
        return order;
    }

    private static Invoice invoice(String status) {
        Invoice invoice = new Invoice();
        invoice.setId(1L);
        invoice.setOrderId(100L);
        invoice.setOrderNo("O100");
        invoice.setUserId(7L);
        invoice.setType(1);
        invoice.setStatus(status);
        invoice.setAmount(new BigDecimal("899.00"));
        return invoice;
    }

    @Test
    void applyUsesOrderAmountSnapshot() {
        Mockito.when(orderMapper.selectOne(any())).thenReturn(order("COMPLETED"));
        Mockito.when(invoiceMapper.selectCount(any())).thenReturn(0L);

        Invoice applied = service.apply(7L, new InvoiceRequests.Apply("O100", 1, "张三", null, "a@b.com"));

        assertEquals(new BigDecimal("899.00"), applied.getAmount());
        assertEquals("APPLIED", applied.getStatus());
        assertEquals(100L, applied.getOrderId());
        assertNull(applied.getTaxNo());
        Mockito.verify(auditService).record(eq("INVOICE_APPLY"), eq("INVOICE"), eq(1L), anyString());
    }

    @Test
    void applyRejectsUncompletedOrder() {
        Mockito.when(orderMapper.selectOne(any())).thenReturn(order("PAID"));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.apply(7L, new InvoiceRequests.Apply("O100", 1, "张三", null, null)));

        assertTrue(error.getMessage().contains("完成"));
        Mockito.verify(invoiceMapper, Mockito.never()).insert(any(Invoice.class));
    }

    @Test
    void applyRejectsOtherUsersOrder() {
        Mockito.when(orderMapper.selectOne(any())).thenReturn(order("COMPLETED"));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.apply(8L, new InvoiceRequests.Apply("O100", 1, "张三", null, null)));

        assertEquals(403, error.getCode());
    }

    @Test
    void applyRejectsDuplicate() {
        Mockito.when(orderMapper.selectOne(any())).thenReturn(order("COMPLETED"));
        Mockito.when(invoiceMapper.selectCount(any())).thenReturn(1L);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.apply(7L, new InvoiceRequests.Apply("O100", 1, "张三", null, null)));

        assertTrue(error.getMessage().contains("已申请"));
    }

    @Test
    void applyRequiresTaxNumberForCompany() {
        Mockito.when(orderMapper.selectOne(any())).thenReturn(order("COMPLETED"));

        BusinessException missing = assertThrows(BusinessException.class,
                () -> service.apply(7L, new InvoiceRequests.Apply("O100", 2, "某某公司", null, null)));
        assertTrue(missing.getMessage().contains("税"));

        BusinessException invalid = assertThrows(BusinessException.class,
                () -> service.apply(7L, new InvoiceRequests.Apply("O100", 2, "某某公司", "123", null)));
        assertTrue(invalid.getMessage().contains("税"));
    }

    @Test
    void issueGeneratesInvoiceNumberAndMarksIssued() {
        Invoice applied = invoice("APPLIED");
        Invoice issued = invoice("ISSUED");
        issued.setInvoiceNo("INV20261106000001");
        Mockito.when(invoiceMapper.selectById(1L)).thenReturn(applied, issued);
        Mockito.when(invoiceMapper.selectCount(any())).thenReturn(0L);
        Mockito.when(invoiceMapper.update(any(), any())).thenReturn(1);

        Invoice result = service.issue(1L);

        assertEquals("ISSUED", result.getStatus());
        assertTrue(result.getInvoiceNo().startsWith("INV"));
        Mockito.verify(auditService).record(eq("INVOICE_ISSUE"), eq("INVOICE"), eq(1L), anyString());
    }

    @Test
    void issueRejectsAlreadyIssued() {
        Mockito.when(invoiceMapper.selectById(1L)).thenReturn(invoice("ISSUED"));

        BusinessException error = assertThrows(BusinessException.class, () -> service.issue(1L));

        assertTrue(error.getMessage().contains("待开具"));
    }

    @Test
    void voidRequiresApprovedRefund() {
        Mockito.when(invoiceMapper.selectById(1L)).thenReturn(invoice("ISSUED"));
        Mockito.when(afterSaleMapper.selectCount(any())).thenReturn(0L);

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.voidInvoice(1L, "退款红冲"));

        assertTrue(error.getMessage().contains("退款"));
        Mockito.verify(invoiceMapper, Mockito.never()).update(any(), any());
    }

    @Test
    void voidMarksVoidedWhenRefundApproved() {
        Invoice issued = invoice("ISSUED");
        Invoice voided = invoice("VOIDED");
        voided.setVoidReason("退款红冲");
        Mockito.when(invoiceMapper.selectById(1L)).thenReturn(issued, voided);
        Mockito.when(afterSaleMapper.selectCount(any())).thenReturn(1L);
        Mockito.when(invoiceMapper.update(any(), any())).thenReturn(1);
        Invoice result = service.voidInvoice(1L, "退款红冲");

        assertEquals("VOIDED", result.getStatus());
        Mockito.verify(invoiceMapper).update(any(), any());
        Mockito.verify(auditService).record(eq("INVOICE_VOID"), eq("INVOICE"), eq(1L), anyString());
    }
}

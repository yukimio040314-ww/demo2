package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.example.mall.common.BusinessException;
import com.example.mall.dto.InvoiceRequests;
import com.example.mall.entity.AfterSale;
import com.example.mall.entity.Invoice;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.AfterSaleMapper;
import com.example.mall.mapper.InvoiceMapper;
import com.example.mall.mapper.TradeOrderMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 电子发票：一单一票、金额取订单快照、状态机 APPLIED → ISSUED → VOIDED（或 APPLIED → REJECTED）。
 * 本期只做申请与开具记录，PDF 由前端按记录渲染，避免引入 PDF 依赖。
 */
@Service
public class InvoiceService {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final List<String> STATUSES = List.of("APPLIED", "ISSUED", "REJECTED", "VOIDED");

    private final InvoiceMapper invoiceMapper;
    private final TradeOrderMapper orderMapper;
    private final AfterSaleMapper afterSaleMapper;
    private final AuditService auditService;

    public InvoiceService(InvoiceMapper invoiceMapper, TradeOrderMapper orderMapper,
                          AfterSaleMapper afterSaleMapper, AuditService auditService) {
        this.invoiceMapper = invoiceMapper;
        this.orderMapper = orderMapper;
        this.afterSaleMapper = afterSaleMapper;
        this.auditService = auditService;
    }

    @Transactional
    public Invoice apply(Long userId, InvoiceRequests.Apply request) {
        int type = request.type();
        if (type != 1 && type != 2) throw new BusinessException("发票类型无效");
        String taxNo = trimToNull(request.taxNo());
        if (type == 2) {
            if (taxNo == null || !taxNo.matches("[0-9A-Za-z]{15,20}")) throw new BusinessException("企业发票需填写 15-20 位纳税人识别号");
        } else {
            taxNo = null;
        }

        TradeOrder order = orderMapper.selectOne(new LambdaQueryWrapper<TradeOrder>().eq(TradeOrder::getOrderNo, request.orderNo()));
        if (order == null) throw new BusinessException(404, "订单不存在");
        if (!userId.equals(order.getUserId())) throw new BusinessException(403, "无权为该订单申请开票");
        if (!"COMPLETED".equals(order.getStatus())) throw new BusinessException("订单完成后才能申请开票");
        if (invoiceMapper.selectCount(new LambdaQueryWrapper<Invoice>().eq(Invoice::getOrderId, order.getId())) > 0) {
            throw new BusinessException("该订单已申请过发票");
        }

        Invoice invoice = new Invoice();
        invoice.setOrderId(order.getId());
        invoice.setOrderNo(order.getOrderNo());
        invoice.setUserId(userId);
        invoice.setType(type);
        invoice.setTitle(request.title().trim());
        invoice.setTaxNo(taxNo);
        // 金额取订单实付快照，不重算商品现价
        invoice.setAmount(order.getTotalAmount());
        invoice.setEmail(trimToNull(request.email()));
        invoice.setStatus("APPLIED");
        invoice.setCreatedAt(LocalDateTime.now());
        try {
            invoiceMapper.insert(invoice);
        } catch (DuplicateKeyException e) {
            throw new BusinessException("该订单已申请过发票");
        }
        auditService.record("INVOICE_APPLY", "INVOICE", invoice.getId(), "orderNo=" + invoice.getOrderNo() + ",amount=" + invoice.getAmount());
        return invoice;
    }

    public List<Invoice> mine(Long userId) {
        return invoiceMapper.selectList(new LambdaQueryWrapper<Invoice>().eq(Invoice::getUserId, userId).orderByDesc(Invoice::getId));
    }

    public List<Invoice> list(String status) {
        if (status != null && !status.isBlank() && !STATUSES.contains(status)) throw new BusinessException("发票状态无效");
        return invoiceMapper.selectList(new LambdaQueryWrapper<Invoice>()
                .eq(status != null && !status.isBlank(), Invoice::getStatus, status)
                .orderByDesc(Invoice::getId));
    }

    @Transactional
    public Invoice issue(Long id) {
        Invoice invoice = require(id);
        if (!"APPLIED".equals(invoice.getStatus())) throw new BusinessException("仅待开具的发票可以开具");
        LocalDateTime now = LocalDateTime.now();
        for (int attempt = 0; attempt < 5; attempt++) {
            String invoiceNo = nextInvoiceNo(now);
            if (invoiceMapper.selectCount(new LambdaQueryWrapper<Invoice>().eq(Invoice::getInvoiceNo, invoiceNo)) > 0) continue;
            try {
                int updated = invoiceMapper.update(null, new LambdaUpdateWrapper<Invoice>()
                        .eq(Invoice::getId, id)
                        .eq(Invoice::getStatus, "APPLIED")
                        .set(Invoice::getStatus, "ISSUED")
                        .set(Invoice::getInvoiceNo, invoiceNo)
                        .set(Invoice::getIssuedAt, now)
                        .set(Invoice::getUpdatedAt, now));
                if (updated != 1) throw new BusinessException("发票状态已变更，请刷新后重试");
                auditService.record("INVOICE_ISSUE", "INVOICE", id, "invoiceNo=" + invoiceNo);
                return invoiceMapper.selectById(id);
            } catch (DuplicateKeyException e) {
                // 发票号并发撞车：换号重试
            }
        }
        throw new BusinessException("发票号生成冲突，请重试");
    }

    @Transactional
    public Invoice reject(Long id, String reason) {
        Invoice invoice = require(id);
        if (!"APPLIED".equals(invoice.getStatus())) throw new BusinessException("仅待开具的发票可以驳回");
        int updated = invoiceMapper.update(null, new LambdaUpdateWrapper<Invoice>()
                .eq(Invoice::getId, id)
                .eq(Invoice::getStatus, "APPLIED")
                .set(Invoice::getStatus, "REJECTED")
                .set(Invoice::getRejectReason, truncate(reason, 250))
                .set(Invoice::getUpdatedAt, LocalDateTime.now()));
        if (updated != 1) throw new BusinessException("发票状态已变更，请刷新后重试");
        auditService.record("INVOICE_REJECT", "INVOICE", id, "reason=" + truncate(reason, 120));
        return invoiceMapper.selectById(id);
    }

    /** 红冲：必须是已开具且订单存在已通过的退款，否则不允许 */
    @Transactional
    public Invoice voidInvoice(Long id, String reason) {
        Invoice invoice = require(id);
        if (!"ISSUED".equals(invoice.getStatus())) throw new BusinessException("仅已开具的发票可以红冲");
        // 只有"退货退款/仅退款"才构成红冲依据；换货不涉及退款，不能作为红冲理由
        long refunded = afterSaleMapper.selectCount(new LambdaQueryWrapper<AfterSale>()
                .eq(AfterSale::getOrderId, invoice.getOrderId())
                .eq(AfterSale::getStatus, "APPROVED")
                .in(AfterSale::getType, "REFUND", "RETURN"));
        if (refunded == 0) throw new BusinessException("该订单尚无已通过的退款，不能红冲发票");
        int updated = invoiceMapper.update(null, new LambdaUpdateWrapper<Invoice>()
                .eq(Invoice::getId, id)
                .eq(Invoice::getStatus, "ISSUED")
                .set(Invoice::getStatus, "VOIDED")
                .set(Invoice::getVoidReason, truncate(reason, 250))
                .set(Invoice::getUpdatedAt, LocalDateTime.now()));
        if (updated != 1) throw new BusinessException("发票状态已变更，请刷新后重试");
        auditService.record("INVOICE_VOID", "INVOICE", id, "reason=" + truncate(reason, 120));
        return invoiceMapper.selectById(id);
    }

    private Invoice require(Long id) {
        Invoice invoice = invoiceMapper.selectById(id);
        if (invoice == null) throw new BusinessException(404, "发票不存在");
        return invoice;
    }

    private String nextInvoiceNo(LocalDateTime now) {
        int serial = ThreadLocalRandom.current().nextInt(100000, 1000000);
        return "INV" + DAY.format(now) + serial;
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }
}

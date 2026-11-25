package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.common.BusinessException;
import com.example.mall.dto.TradeRequests;
import com.example.mall.entity.AfterSale;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.AfterSaleMapper;
import com.example.mall.mapper.TradeOrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AfterSaleService {
    private final AfterSaleMapper afterSaleMapper;
    private final TradeOrderMapper orderMapper;
    private final AuditService auditService;
    private final RefundService refundService;
    public AfterSaleService(AfterSaleMapper afterSaleMapper, TradeOrderMapper orderMapper, AuditService auditService, RefundService refundService) { this.afterSaleMapper = afterSaleMapper; this.orderMapper = orderMapper; this.auditService = auditService; this.refundService = refundService; }
    @Transactional public AfterSale apply(Long userId, TradeRequests.AfterSaleCreate request) { TradeOrder order = orderMapper.selectById(request.orderId()); if (order == null || !userId.equals(order.getUserId())) throw new BusinessException(403, "无权申请该订单售后"); if (!List.of("PAID", "SHIPPED", "COMPLETED").contains(order.getStatus())) throw new BusinessException("当前订单不可申请售后"); Long active = afterSaleMapper.selectCount(new LambdaQueryWrapper<AfterSale>().eq(AfterSale::getOrderId, order.getId()).in(AfterSale::getStatus, "PENDING_REVIEW", "APPROVED")); if (active > 0) throw new BusinessException("该订单已有处理中或已通过的售后申请"); AfterSale afterSale = new AfterSale(); afterSale.setAfterSaleNo("AS" + System.currentTimeMillis() + UUID.randomUUID().toString().substring(0, 4)); afterSale.setOrderId(order.getId()); afterSale.setUserId(userId); afterSale.setType(request.type()); afterSale.setReason(request.reason()); afterSale.setAmount("EXCHANGE".equals(request.type()) ? java.math.BigDecimal.ZERO : order.getTotalAmount()); afterSale.setStatus("PENDING_REVIEW"); afterSaleMapper.insert(afterSale); return afterSale; }
    public List<AfterSale> list(Long userId) { return fillRefundNo(afterSaleMapper.selectList(new LambdaQueryWrapper<AfterSale>().eq(AfterSale::getUserId, userId).orderByDesc(AfterSale::getId))); }
    public List<AfterSale> reviewList(Long operatorId, String role) { if ("ADMIN".equals(role)) return fillRefundNo(afterSaleMapper.selectList(new LambdaQueryWrapper<AfterSale>().orderByDesc(AfterSale::getId))); if ("SELLER".equals(role)) return fillRefundNo(afterSaleMapper.selectBySeller(operatorId)); throw new BusinessException(403, "无权查看售后审核列表"); }

    /** 把退款单号回填到售后单，列表上能直接看到"这笔退款对应哪条流水"。 */
    private List<AfterSale> fillRefundNo(List<AfterSale> items) {
        if (items.isEmpty()) return items;
        Map<String, String> refundNos = refundService.refundNosOf(
                items.stream().map(AfterSale::getAfterSaleNo).filter(no -> no != null).toList());
        for (AfterSale item : items) item.setRefundNo(refundNos.get(item.getAfterSaleNo()));
        return items;
    }
    /**
     * 审核售后单。通过时同时登记退款流水（换货除外），保证"售后通过"与"有退款记录"一致；
     * 重复审核由状态条件更新拦住，流水再由售后单号唯一键兜底。
     */
    @Transactional
    public void audit(Long operatorId, String role, Long id, boolean approved, String remark) {
        AfterSale item = afterSaleMapper.selectById(id);
        if (item == null) throw new BusinessException(404, "售后单不存在");
        if ("SELLER".equals(role) && orderMapper.ownedExclusivelyBySeller(operatorId, item.getOrderId()) != 1) throw new BusinessException(403, "无权审核其他商家的售后单");
        if (!"ADMIN".equals(role) && !"SELLER".equals(role)) throw new BusinessException(403, "无权审核售后单");
        if (afterSaleMapper.auditIfPending(id, approved ? "APPROVED" : "REJECTED", remark) != 1) throw new BusinessException("售后单已处理，请勿重复审核");
        if (approved) refundService.record(item, orderMapper.selectById(item.getOrderId()));
        auditService.record("AFTER_SALE_AUDIT", "AFTER_SALE", id, "approved=" + approved + ", remark=" + remark);
    }
}

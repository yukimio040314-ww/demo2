package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.entity.AfterSale;
import com.example.mall.entity.RefundRecord;
import com.example.mall.entity.TradeOrder;
import com.example.mall.mapper.RefundRecordMapper;
import com.example.mall.mapper.StatsMapper;
import com.example.mall.mapper.TradeOrderMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 退款流水：售后审核通过时登记一笔，金额取售后单快照。
 *
 * <p>换货不涉及资金，不产生流水；同一售后单重复审核由 {@code uk_refund_after_sale} 兜底。
 * 退款只记账、不回补库存也不返券——这两件事需要人工或独立流程，不在自动退款里做。</p>
 */
@Service
public class RefundService {
    private static final List<String> REFUND_TYPES = List.of("REFUND", "RETURN");

    private final RefundRecordMapper refundMapper;
    private final StatsMapper statsMapper;
    private final TradeOrderMapper orderMapper;

    public RefundService(RefundRecordMapper refundMapper, StatsMapper statsMapper, TradeOrderMapper orderMapper) {
        this.refundMapper = refundMapper;
        this.statsMapper = statsMapper;
        this.orderMapper = orderMapper;
    }

    /**
     * 返回是否真的写了一笔流水；换货或重复审核返回 false。
     *
     * <p>流水写入成功后回写订单的已退金额与退款状态，订单列表才不会出现"钱退了但还显示待发货"。
     * 回写只在流水确实新增时执行，重复审核不会二次累加。</p>
     */
    public boolean record(AfterSale afterSale, TradeOrder order) {
        if (afterSale == null || order == null) return false;
        if (!REFUND_TYPES.contains(afterSale.getType())) return false;
        if (afterSale.getAmount() == null || afterSale.getAmount().signum() <= 0) return false;
        RefundRecord record = new RefundRecord();
        record.setRefundNo("RF" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + UUID.randomUUID().toString().substring(0, 4));
        record.setAfterSaleNo(afterSale.getAfterSaleNo());
        record.setOrderId(order.getId());
        record.setOrderNo(order.getOrderNo());
        record.setUserId(afterSale.getUserId());
        record.setSellerId(statsMapper.sellerIdOfOrder(order.getId()));
        record.setType(afterSale.getType());
        record.setAmount(afterSale.getAmount());
        if (refundMapper.insertIgnore(record) != 1) return false;
        orderMapper.applyRefund(order.getId(), afterSale.getAmount());
        return true;
    }

    public List<RefundRecord> listByOrder(Long orderId) {
        return refundMapper.listByOrder(orderId);
    }

    /** 售后列表回填退款单号：一次 IN 查询，不做逐单查询。 */
    public Map<String, String> refundNosOf(List<String> afterSaleNos) {
        if (afterSaleNos == null || afterSaleNos.isEmpty()) return Map.of();
        return refundMapper.selectList(new LambdaQueryWrapper<RefundRecord>()
                        .select(RefundRecord::getAfterSaleNo, RefundRecord::getRefundNo)
                        .in(RefundRecord::getAfterSaleNo, afterSaleNos))
                .stream().collect(Collectors.toMap(RefundRecord::getAfterSaleNo, RefundRecord::getRefundNo,
                        (existing, duplicate) -> existing));
    }
}

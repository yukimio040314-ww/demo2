package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.common.BusinessException;
import com.example.mall.dto.CouponRequests;
import com.example.mall.entity.Coupon;
import com.example.mall.entity.UserCoupon;
import com.example.mall.mapper.CouponMapper;
import com.example.mall.mapper.UserCouponMapper;
import com.example.mall.vo.CouponVo;
import com.example.mall.vo.OrderPreview;
import com.example.mall.vo.UserCouponView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 优惠券：领券、试算、锁券、核销、释放。
 *
 * <p>金额口径见《毕设业务扩展设计方案》5.4：应付 = 商品原价 − 券优惠，首期无运费、不叠加会员与积分。
 * 金额只由服务端按商品快照计算，任何接口都不接受前端传入的最终金额。</p>
 */
@Service
public class CouponService {
    private static final Logger log = LoggerFactory.getLogger(CouponService.class);
    private static final BigDecimal MIN_PAYABLE = new BigDecimal("0.01");

    private final CouponMapper couponMapper;
    private final UserCouponMapper userCouponMapper;
    private final AuditService auditService;

    public CouponService(CouponMapper couponMapper, UserCouponMapper userCouponMapper, AuditService auditService) {
        this.couponMapper = couponMapper;
        this.userCouponMapper = userCouponMapper;
        this.auditService = auditService;
    }

    // ---------------------------------------------------------------- 买家侧

    /** 领券中心：只展示发放中或已结束的券，并给出"我能不能领"的原因。 */
    public List<CouponVo> onSale(Long userId) {
        LocalDateTime now = LocalDateTime.now();
        List<Coupon> coupons = couponMapper.selectList(new LambdaQueryWrapper<Coupon>()
                .eq(Coupon::getStatus, 1)
                .isNull(Coupon::getDeletedAt)
                .ge(Coupon::getEndAt, now.minusDays(7))
                .orderByDesc(Coupon::getDiscountAmount));
        Map<Long, Integer> claimed = claimedCount(userId);
        List<CouponVo> result = new ArrayList<>();
        for (Coupon coupon : coupons) result.add(toVo(coupon, claimed.getOrDefault(coupon.getId(), 0), now));
        return result;
    }

    /**
     * 领取：原子占位 + 唯一键防重复提交，允许按 perUserLimit 多次领取。
     *
     * <p>隔离级别显式降到 READ COMMITTED：并发撞键重试时必须读到其它事务刚提交的序号，
     * 默认的 REPEATABLE READ 会让重试始终看到同一快照，导致合法的第 2、3 张券永远取号失败。</p>
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CouponVo claim(Long userId, Long couponId) {
        Coupon coupon = couponMapper.selectById(couponId);
        if (coupon == null || coupon.getDeletedAt() != null) throw new BusinessException(404, "优惠券不存在");
        LocalDateTime now = LocalDateTime.now();
        if (coupon.getStatus() == null || coupon.getStatus() != 1) throw new BusinessException("优惠券已停用");
        if (now.isBefore(coupon.getStartAt())) throw new BusinessException("活动尚未开始");
        if (now.isAfter(coupon.getEndAt())) throw new BusinessException("活动已结束");
        int limit = coupon.getPerUserLimit() == null ? 1 : coupon.getPerUserLimit();
        int mine = claimedCount(userId).getOrDefault(couponId, 0);
        if (mine >= limit) throw new BusinessException("每人限领 " + limit + " 张，你已达到上限");
        if (couponMapper.claimSlot(couponId) != 1) throw new BusinessException("优惠券已领完");

        UserCoupon userCoupon = new UserCoupon();
        userCoupon.setCouponId(couponId);
        userCoupon.setUserId(userId);
        userCoupon.setStatus("AVAILABLE");
        userCoupon.setExpireAt(coupon.getEndAt());
        userCoupon.setReceivedAt(now);
        // 并发领取时多个请求会算出同一个 claim_seq，靠 (coupon_id,user_id,claim_seq) 唯一键兜底；
        // 撞键说明序号被别的请求占用，重新取号重试，而不是把这次合法领取直接判成"重复提交"。
        // claim_seq 同时也是"该用户第几张"的序号，超过限领即拒绝，避免重试绕过限领。
        for (int attempt = 0; attempt < 6; attempt++) {
            int seq = nextClaimSeq(userId, couponId);
            if (seq > limit) throw new BusinessException("每人限领 " + limit + " 张，你已达到上限");
            userCoupon.setId(null);
            userCoupon.setClaimSeq(seq);
            try {
                userCouponMapper.insert(userCoupon);
                return toVo(couponMapper.selectById(couponId), seq, now);
            } catch (DuplicateKeyException ignored) {
                // 序号被并发请求抢占，下一轮重新取号
            }
        }
        throw new BusinessException("领取过于频繁，请稍后重试");
    }

    /** 该用户在该券上的下一个可用序号；并发下可能被别的请求同时拿到，由唯一键裁决。 */
    private int nextClaimSeq(Long userId, Long couponId) {
        UserCoupon last = userCouponMapper.selectOne(new LambdaQueryWrapper<UserCoupon>()
                .eq(UserCoupon::getUserId, userId).eq(UserCoupon::getCouponId, couponId)
                .orderByDesc(UserCoupon::getClaimSeq).last("LIMIT 1"));
        return last == null || last.getClaimSeq() == null ? 1 : last.getClaimSeq() + 1;
    }

    /** 我的券：按状态返回，过期但状态未刷新的按 EXPIRED 展示。 */
    public List<UserCouponView> mine(Long userId, String status) {
        List<UserCoupon> owned = userCouponMapper.selectList(new LambdaQueryWrapper<UserCoupon>()
                .eq(UserCoupon::getUserId, userId)
                .orderByDesc(UserCoupon::getId));
        if (owned.isEmpty()) return List.of();
        Map<Long, Coupon> coupons = new HashMap<>();
        for (Coupon coupon : couponMapper.selectBatchIds(owned.stream().map(UserCoupon::getCouponId).distinct().toList())) {
            coupons.put(coupon.getId(), coupon);
        }
        LocalDateTime now = LocalDateTime.now();
        List<UserCouponView> result = new ArrayList<>();
        for (UserCoupon item : owned) {
            Coupon coupon = coupons.get(item.getCouponId());
            if (coupon == null) continue;
            String effective = "AVAILABLE".equals(item.getStatus()) && item.getExpireAt().isBefore(now) ? "EXPIRED" : item.getStatus();
            if (status != null && !status.isBlank() && !status.equals(effective)) continue;
            result.add(new UserCouponView(item.getId(), coupon.getId(), coupon.getSellerId(), coupon.getName(),
                    coupon.getThresholdAmount(), coupon.getDiscountAmount(), effective, item.getExpireAt(),
                    item.getOrderNo(), item.getUsedAt()));
        }
        return result;
    }

    /** 结算试算：给定商品金额与已选券，返回可用券列表与应付金额。 */
    public OrderPreview preview(Long userId, BigDecimal amount, Long selectedUserCouponId) {
        List<Option> options = options(userId, amount);
        Long selected = null;
        BigDecimal discount = BigDecimal.ZERO;
        for (Option option : options) {
            if (!option.usable()) continue;
            if (selectedUserCouponId != null && selectedUserCouponId.equals(option.userCouponId())) {
                selected = option.userCouponId();
                discount = option.discountAmount();
            }
        }
        if (selected == null && selectedUserCouponId != null) {
            // 选中的券已不可用：试算如实返回 0 优惠，由前端提示重新选择
            log.info("试算所选券不可用 userId={} userCouponId={}", userId, selectedUserCouponId);
        }
        Long best = options.stream().filter(Option::usable)
                .max(Comparator.comparing(Option::discountAmount))
                .map(Option::userCouponId).orElse(null);
        return new OrderPreview(scale(amount), scale(discount), scale(amount.subtract(discount)), best,
                options.stream().map(Option::toView).toList());
    }

    /**
     * 下单前的服务端复核：归属、状态、有效期、门槛、折后至少 0.01 元。
     * 任何一条不满足都抛业务异常，由调用方回滚下单事务。
     */
    public Quote quote(Long userId, Long userCouponId, BigDecimal amount) {
        UserCoupon owned = userCouponMapper.selectById(userCouponId);
        if (owned == null) throw new BusinessException(404, "优惠券不存在");
        if (!userId.equals(owned.getUserId())) throw new BusinessException(403, "不能使用他人的优惠券");
        if (!"AVAILABLE".equals(owned.getStatus())) throw new BusinessException("优惠券已被使用或已锁定");
        if (owned.getExpireAt().isBefore(LocalDateTime.now())) throw new BusinessException("优惠券已过期");
        Coupon coupon = couponMapper.selectById(owned.getCouponId());
        if (coupon == null || coupon.getStatus() == null || coupon.getStatus() != 1) throw new BusinessException("优惠券已停用");
        if (amount.compareTo(coupon.getThresholdAmount()) < 0) {
            throw new BusinessException("未达到使用门槛 ¥" + scale(coupon.getThresholdAmount()) + "，当前商品金额 ¥" + scale(amount));
        }
        BigDecimal discount = coupon.getDiscountAmount().min(amount.subtract(MIN_PAYABLE));
        if (discount.signum() <= 0) throw new BusinessException("订单金额过低，无法使用该券");
        return new Quote(owned.getId(), coupon.getName(), scale(discount));
    }

    /** 条件更新锁券，返回是否锁定成功；失败由调用方抛异常回滚事务。 */
    public boolean lock(Long userCouponId, Long userId, Long orderId, String orderNo) {
        return userCouponMapper.lock(userCouponId, userId, orderId, orderNo) == 1;
    }

    /** 取消/超时关单释放，幂等：只有 LOCKED 才回退。 */
    public void release(Long orderId) {
        userCouponMapper.releaseByOrder(orderId);
    }

    /** 支付成功核销。 */
    public void use(Long orderId) {
        userCouponMapper.useByOrder(orderId, LocalDateTime.now());
    }

    // ---------------------------------------------------------------- 商家侧

    public List<CouponVo> sellerCoupons(Long sellerId) {
        LocalDateTime now = LocalDateTime.now();
        List<Coupon> coupons = couponMapper.selectList(new LambdaQueryWrapper<Coupon>()
                .eq(Coupon::getSellerId, sellerId)
                .isNull(Coupon::getDeletedAt)
                .orderByDesc(Coupon::getId));
        List<CouponVo> result = new ArrayList<>();
        for (Coupon coupon : coupons) result.add(toVo(coupon, 0, now));
        return result;
    }

    @Transactional
    public CouponVo create(Long sellerId, CouponRequests.Save request) {
        if (request.discountAmount().compareTo(request.thresholdAmount()) > 0) {
            throw new BusinessException("优惠金额不能大于使用门槛");
        }
        if (!request.endAt().isAfter(request.startAt())) throw new BusinessException("结束时间必须晚于开始时间");
        if (request.endAt().isBefore(LocalDateTime.now())) throw new BusinessException("结束时间不能早于当前时间");
        Coupon coupon = new Coupon();
        coupon.setSellerId(sellerId);
        coupon.setName(request.name().trim());
        coupon.setThresholdAmount(scale(request.thresholdAmount()));
        coupon.setDiscountAmount(scale(request.discountAmount()));
        coupon.setTotalQuantity(request.totalQuantity());
        coupon.setClaimedQuantity(0);
        coupon.setPerUserLimit(request.perUserLimit());
        coupon.setStartAt(request.startAt());
        coupon.setEndAt(request.endAt());
        coupon.setStatus(1);
        couponMapper.insert(coupon);
        auditService.record("COUPON_CREATE", "COUPON", coupon.getId(),
                "name=" + coupon.getName() + ", threshold=" + coupon.getThresholdAmount() + ", discount=" + coupon.getDiscountAmount());
        return toVo(coupon, 0, LocalDateTime.now());
    }

    @Transactional
    public void changeStatus(Long sellerId, Long id, int status) {
        if (status != 0 && status != 1) throw new BusinessException("券状态无效");
        Coupon coupon = couponMapper.selectById(id);
        if (coupon == null || coupon.getDeletedAt() != null) throw new BusinessException(404, "优惠券不存在");
        if (!sellerId.equals(coupon.getSellerId())) throw new BusinessException(403, "无权操作该优惠券");
        coupon.setStatus(status);
        couponMapper.updateById(coupon);
        auditService.record("COUPON_STATUS_UPDATE", "COUPON", id, "status=" + status);
    }

    /**
     * 删除券模板，返回处理方式：DELETED（物理删除）/ HIDDEN（软删除隐藏）。
     *
     * <p>分流依据是"有没有人领过"：没人领时物理删除最干净，不会留下任何引用；
     * 已经领出去的券必须保留模板行，否则用户的"我的券"会丢失券名与门槛，
     * 历史订单里的 user_coupon_id 也会指空。因此只把 deleted_at 打上，模板从
     * 商家列表与领券中心消失，已领的券照常可用到过期。</p>
     *
     * <p>注意与"停用"的区别：停用（status=0）会立刻让已领的券无法使用；
     * 删除只停止对外发放，不影响已发权益。</p>
     */
    @Transactional
    public String delete(Long sellerId, Long id) {
        Coupon coupon = couponMapper.selectById(id);
        if (coupon == null || coupon.getDeletedAt() != null) throw new BusinessException(404, "优惠券不存在");
        if (!sellerId.equals(coupon.getSellerId())) throw new BusinessException(403, "无权操作该优惠券");
        long claimed = userCouponMapper.selectCount(new LambdaQueryWrapper<UserCoupon>()
                .eq(UserCoupon::getCouponId, id));
        if (claimed == 0) {
            couponMapper.deleteById(id);
            auditService.record("COUPON_DELETE", "COUPON", id,
                    "mode=PHYSICAL, name=" + coupon.getName());
            return "DELETED";
        }
        if (couponMapper.softDelete(id) != 1) throw new BusinessException("优惠券状态已变化，请刷新后重试");
        auditService.record("COUPON_DELETE", "COUPON", id,
                "mode=SOFT, claimed=" + claimed + ", name=" + coupon.getName());
        return "HIDDEN";
    }

    /** 定时把过期未用的券标记为 EXPIRED，避免列表长期显示"可用"。 */
    @Scheduled(fixedDelayString = "${mall.coupon.expire-scan-delay-ms:600000}")
    @Transactional
    public void expireOverdue() {
        int changed = userCouponMapper.expireOverdue();
        if (changed > 0) log.info("优惠券过期处理：{} 张", changed);
    }

    // ---------------------------------------------------------------- 内部

    public record Quote(Long userCouponId, String couponName, BigDecimal discount) {
    }

    private record Option(Long userCouponId, String name, BigDecimal thresholdAmount, BigDecimal discountAmount,
                          boolean usable, String reason, LocalDateTime expireAt) {

        OrderPreview.Option toView() {
            return new OrderPreview.Option(userCouponId, name, thresholdAmount, discountAmount, usable, reason, expireAt);
        }
    }

    private List<Option> options(Long userId, BigDecimal amount) {
        List<UserCoupon> owned = userCouponMapper.selectList(new LambdaQueryWrapper<UserCoupon>()
                .eq(UserCoupon::getUserId, userId).eq(UserCoupon::getStatus, "AVAILABLE")
                .ge(UserCoupon::getExpireAt, LocalDateTime.now())
                .orderByAsc(UserCoupon::getExpireAt));
        if (owned.isEmpty()) return List.of();
        Map<Long, Coupon> coupons = new HashMap<>();
        for (Coupon coupon : couponMapper.selectBatchIds(owned.stream().map(UserCoupon::getCouponId).distinct().toList())) {
            coupons.put(coupon.getId(), coupon);
        }
        List<Option> options = new ArrayList<>();
        for (UserCoupon item : owned) {
            Coupon coupon = coupons.get(item.getCouponId());
            if (coupon == null || coupon.getStatus() == null || coupon.getStatus() != 1) continue;
            boolean reached = amount.compareTo(coupon.getThresholdAmount()) >= 0;
            BigDecimal discount = coupon.getDiscountAmount().min(amount.subtract(MIN_PAYABLE)).max(BigDecimal.ZERO);
            boolean usable = reached && discount.signum() > 0;
            String reason = usable ? null
                    : !reached ? "还差 ¥" + scale(coupon.getThresholdAmount().subtract(amount)) + " 可用"
                    : "订单金额过低，无法使用";
            options.add(new Option(item.getId(), coupon.getName(), coupon.getThresholdAmount(),
                    usable ? scale(discount) : scale(coupon.getDiscountAmount()), usable, reason, item.getExpireAt()));
        }
        options.sort(Comparator.comparing(Option::usable).reversed()
                .thenComparing(Option::discountAmount, Comparator.reverseOrder()));
        return options;
    }

    private Map<Long, Integer> claimedCount(Long userId) {
        Map<Long, Integer> counts = new HashMap<>();
        if (userId == null) return counts;
        for (UserCoupon item : userCouponMapper.selectList(new LambdaQueryWrapper<UserCoupon>().eq(UserCoupon::getUserId, userId))) {
            counts.merge(item.getCouponId(), 1, Integer::sum);
        }
        return counts;
    }

    private CouponVo toVo(Coupon coupon, int claimedByMe, LocalDateTime now) {
        int total = coupon.getTotalQuantity() == null ? 0 : coupon.getTotalQuantity();
        int claimed = coupon.getClaimedQuantity() == null ? 0 : coupon.getClaimedQuantity();
        int remaining = Math.max(0, total - claimed);
        boolean onSale = coupon.getStatus() != null && coupon.getStatus() == 1
                && !now.isBefore(coupon.getStartAt()) && !now.isAfter(coupon.getEndAt());
        String reason = null;
        if (coupon.getStatus() == null || coupon.getStatus() != 1) reason = "已停用";
        else if (now.isBefore(coupon.getStartAt())) reason = "未开始";
        else if (now.isAfter(coupon.getEndAt())) reason = "已结束";
        else if (remaining <= 0) reason = "已领完";
        else if (coupon.getPerUserLimit() != null && claimedByMe >= coupon.getPerUserLimit()) {
            reason = "每人限领 " + coupon.getPerUserLimit() + " 张";
        }
        return new CouponVo(coupon.getId(), coupon.getSellerId(), coupon.getName(), coupon.getThresholdAmount(),
                coupon.getDiscountAmount(), total, claimed, remaining,
                coupon.getPerUserLimit() == null ? 1 : coupon.getPerUserLimit(),
                coupon.getStartAt(), coupon.getEndAt(), onSale, claimedByMe, reason == null, reason);
    }

    private static BigDecimal scale(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }
}

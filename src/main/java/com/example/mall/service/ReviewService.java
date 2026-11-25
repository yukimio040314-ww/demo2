package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.mall.common.BusinessException;
import com.example.mall.common.PageResult;
import com.example.mall.dto.ReviewRequests;
import com.example.mall.entity.AfterSale;
import com.example.mall.entity.OrderItem;
import com.example.mall.entity.Product;
import com.example.mall.entity.ProductReview;
import com.example.mall.entity.TradeOrder;
import com.example.mall.entity.User;
import com.example.mall.mapper.AfterSaleMapper;
import com.example.mall.mapper.OrderItemMapper;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.ProductReviewMapper;
import com.example.mall.mapper.TradeOrderMapper;
import com.example.mall.mapper.UserMapper;
import com.example.mall.vo.ReviewView;
import com.example.mall.vo.ReviewViews;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 交易评价：仅已完成的本人订单明细可评，一明细一条首评。
 *
 * <p>商品口碑只统计可见首评，隐藏与恢复由管理端操作并写审计；商家只能回复本店商品的评价。</p>
 */
@Service
public class ReviewService {
    private static final int WINDOW_DAYS = 30;
    private static final int MAX_PAGE_SIZE = 50;

    private final ProductReviewMapper reviewMapper;
    private final OrderItemMapper itemMapper;
    private final TradeOrderMapper orderMapper;
    private final ProductMapper productMapper;
    private final AfterSaleMapper afterSaleMapper;
    private final UserMapper userMapper;
    private final AuditService auditService;

    public ReviewService(ProductReviewMapper reviewMapper, OrderItemMapper itemMapper, TradeOrderMapper orderMapper,
                         ProductMapper productMapper, AfterSaleMapper afterSaleMapper, UserMapper userMapper,
                         AuditService auditService) {
        this.reviewMapper = reviewMapper;
        this.itemMapper = itemMapper;
        this.orderMapper = orderMapper;
        this.productMapper = productMapper;
        this.afterSaleMapper = afterSaleMapper;
        this.userMapper = userMapper;
        this.auditService = auditService;
    }

    /** 商品评价区分页 + 口碑汇总，公开可访问。 */
    public ReviewViews.Page page(Long productId, int page, int size) {
        if (productMapper.selectById(productId) == null) throw new BusinessException(404, "商品不存在");
        Page<ProductReview> query = new Page<>(Math.max(1, page), Math.min(Math.max(1, size), MAX_PAGE_SIZE));
        reviewMapper.selectPage(query, new LambdaQueryWrapper<ProductReview>()
                .eq(ProductReview::getProductId, productId)
                .eq(ProductReview::getStatus, "VISIBLE")
                .orderByDesc(ProductReview::getId));
        return new ReviewViews.Page(summary(productId), resultOf(query, namesOf(query.getRecords()), null));
    }

    @Transactional
    public ReviewView submit(Long userId, ReviewRequests.Save request) {
        OrderItem item = itemMapper.selectById(request.orderItemId());
        if (item == null) throw new BusinessException(404, "订单明细不存在");
        TradeOrder order = orderMapper.selectById(item.getOrderId());
        if (order == null) throw new BusinessException(404, "订单不存在");
        if (!userId.equals(order.getUserId())) throw new BusinessException(403, "无权评价他人订单");
        if (!"COMPLETED".equals(order.getStatus())) throw new BusinessException("订单完成后才能评价");
        if (order.getCompletedAt() != null && order.getCompletedAt().plusDays(WINDOW_DAYS).isBefore(LocalDateTime.now())) {
            throw new BusinessException("评价期限已过（确认收货后 30 天内可评价）");
        }
        if (fullyRefunded(order)) throw new BusinessException("该订单已全额退款，不能评价");
        Product product = productMapper.selectById(item.getProductId());
        if (product == null) throw new BusinessException(404, "商品不存在");

        ProductReview review = new ProductReview();
        review.setOrderId(order.getId());
        review.setOrderItemId(item.getId());
        review.setProductId(item.getProductId());
        review.setUserId(userId);
        review.setSellerId(product.getSellerId());
        review.setRating(request.rating());
        review.setContent(request.content().trim());
        review.setAnonymous(Boolean.TRUE.equals(request.anonymous()) ? 1 : 0);
        review.setStatus("VISIBLE");
        try {
            reviewMapper.insert(review);
        } catch (DuplicateKeyException exception) {
            // 唯一键 uk_review_item 兜底：并发或重复提交都只会有一条首评
            throw new BusinessException("该商品已评价过");
        }
        return toView(reviewMapper.selectById(review.getId()), nickname(userId), userId);
    }

    /** 我的评价：待评价明细 + 已发表评价。 */
    public ReviewViews.Mine mine(Long userId) {
        List<TradeOrder> orders = orderMapper.selectList(new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getUserId, userId).eq(TradeOrder::getStatus, "COMPLETED")
                .orderByDesc(TradeOrder::getId).last("LIMIT 20"));
        Set<Long> reviewed = reviewMapper.selectList(new LambdaQueryWrapper<ProductReview>()
                        .eq(ProductReview::getUserId, userId)).stream()
                .map(ProductReview::getOrderItemId).collect(Collectors.toCollection(HashSet::new));
        List<ReviewViews.Pending> pending = new ArrayList<>();
        for (TradeOrder order : orders) {
            if (fullyRefunded(order)) continue;
            for (OrderItem item : itemMapper.selectList(new LambdaQueryWrapper<OrderItem>().eq(OrderItem::getOrderId, order.getId()))) {
                if (reviewed.contains(item.getId())) continue;
                pending.add(new ReviewViews.Pending(item.getId(), order.getId(), order.getOrderNo(), item.getProductId(),
                        item.getProductName(), item.getProductImage(), item.getAmount(), order.getCompletedAt()));
            }
        }
        List<ProductReview> posted = reviewMapper.selectList(new LambdaQueryWrapper<ProductReview>()
                .eq(ProductReview::getUserId, userId).orderByDesc(ProductReview::getId).last("LIMIT 20"));
        Map<Long, String> names = namesOf(posted);
        return new ReviewViews.Mine(pending, posted.stream().map(r -> toView(r, names.get(r.getUserId()), userId)).toList());
    }

    @Transactional
    public void append(Long userId, Long reviewId, String content) {
        ProductReview review = reviewMapper.selectById(reviewId);
        if (review == null) throw new BusinessException(404, "评价不存在");
        if (!userId.equals(review.getUserId())) throw new BusinessException(403, "无权追评他人评价");
        // 条件更新保证"最多一次追评"，并发提交只有一个能成功
        int updated = reviewMapper.update(null, new LambdaUpdateWrapper<ProductReview>()
                .eq(ProductReview::getId, reviewId).isNull(ProductReview::getAppendContent)
                .set(ProductReview::getAppendContent, content.trim())
                .set(ProductReview::getAppendAt, LocalDateTime.now()));
        if (updated != 1) throw new BusinessException("该评价已追评过");
    }

    @Transactional
    public void reply(Long sellerId, Long reviewId, String content) {
        ProductReview review = reviewMapper.selectById(reviewId);
        if (review == null) throw new BusinessException(404, "评价不存在");
        if (!sellerId.equals(review.getSellerId())) throw new BusinessException(403, "无权回复该评价");
        int updated = reviewMapper.update(null, new LambdaUpdateWrapper<ProductReview>()
                .eq(ProductReview::getId, reviewId).isNull(ProductReview::getReplyContent)
                .set(ProductReview::getReplyContent, content.trim())
                .set(ProductReview::getReplyAt, LocalDateTime.now()));
        if (updated != 1) throw new BusinessException("该评价已回复过");
        auditService.record("REVIEW_REPLY", "REVIEW", reviewId, null);
    }

    /** 商家评价管理：包含已隐藏记录，便于自查；回复仍只允许对可见评价。 */
    public PageResult<ReviewView> sellerPage(Long sellerId, int page, int size) {
        Page<ProductReview> query = new Page<>(Math.max(1, page), Math.min(Math.max(1, size), MAX_PAGE_SIZE));
        reviewMapper.selectPage(query, new LambdaQueryWrapper<ProductReview>()
                .eq(ProductReview::getSellerId, sellerId).orderByDesc(ProductReview::getId));
        return resultOf(query, namesOf(query.getRecords()), null);
    }

    /** 管理端治理列表：全平台评价，含隐藏记录。 */
    /** 卖家待回复：本店可见且尚无回复的评价数，供工作台角标使用，不受分页影响。 */
    public long sellerPendingReply(Long sellerId) {
        return reviewMapper.selectCount(new LambdaQueryWrapper<ProductReview>()
                .eq(ProductReview::getSellerId, sellerId)
                .eq(ProductReview::getStatus, "VISIBLE")
                .isNull(ProductReview::getReplyContent));
    }

    public PageResult<ReviewView> adminPage(int page, int size) {
        Page<ProductReview> query = new Page<>(Math.max(1, page), Math.min(Math.max(1, size), MAX_PAGE_SIZE));
        reviewMapper.selectPage(query, new LambdaQueryWrapper<ProductReview>().orderByDesc(ProductReview::getId));
        return resultOf(query, namesOf(query.getRecords()), null);
    }

    @Transactional
    public void changeStatus(Long adminId, Long reviewId, int value, String reason) {
        ProductReview review = reviewMapper.selectById(reviewId);
        if (review == null) throw new BusinessException(404, "评价不存在");
        if (value == 0 && (reason == null || reason.isBlank())) throw new BusinessException("隐藏评价必须填写原因");
        String status = value == 0 ? "HIDDEN" : "VISIBLE";
        if (status.equals(review.getStatus())) throw new BusinessException("评价已处于该状态");
        int updated = reviewMapper.update(null, new LambdaUpdateWrapper<ProductReview>()
                .eq(ProductReview::getId, reviewId).eq(ProductReview::getStatus, review.getStatus())
                .set(ProductReview::getStatus, status)
                .set(ProductReview::getHideReason, value == 0 ? reason.trim() : null));
        if (updated != 1) throw new BusinessException("评价状态已被其他操作变更");
        auditService.record(value == 0 ? "REVIEW_HIDE" : "REVIEW_RESTORE", "REVIEW", reviewId, reason);
    }

    /** 商品口碑：只统计可见首评，追评与回复不重复计数。 */
    public ReviewViews.Summary summary(Long productId) {
        List<ProductReviewMapper.RatingCount> counts = reviewMapper.countByRating(productId);
        long total = counts.stream().mapToLong(ProductReviewMapper.RatingCount::getTotal).sum();
        BigDecimal average = BigDecimal.ZERO;
        if (total > 0) {
            long sum = counts.stream().mapToLong(c -> (long) c.getRating() * c.getTotal()).sum();
            average = BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP);
        }
        Map<Integer, Long> byStar = counts.stream()
                .collect(Collectors.toMap(ProductReviewMapper.RatingCount::getRating, ProductReviewMapper.RatingCount::getTotal));
        List<ReviewViews.Bucket> distribution = IntStream.iterate(5, star -> star - 1).limit(5)
                .mapToObj(star -> new ReviewViews.Bucket(star, byStar.getOrDefault(star, 0L))).toList();
        return new ReviewViews.Summary(total, average, distribution);
    }

    /** 订单是否已全额退款：退货退款与仅退款计入，换货不涉及资金。 */
    private boolean fullyRefunded(TradeOrder order) {
        List<AfterSale> approved = afterSaleMapper.selectList(new LambdaQueryWrapper<AfterSale>()
                .eq(AfterSale::getOrderId, order.getId()).eq(AfterSale::getStatus, "APPROVED")
                .in(AfterSale::getType, "REFUND", "RETURN"));
        BigDecimal refunded = approved.stream().map(AfterSale::getAmount).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return order.getTotalAmount() != null && refunded.compareTo(order.getTotalAmount()) >= 0;
    }

    private Map<Long, String> namesOf(List<ProductReview> reviews) {
        Set<Long> ids = reviews.stream().map(ProductReview::getUserId).collect(Collectors.toSet());
        if (ids.isEmpty()) return Map.of();
        return userMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(User::getId, user -> nickname(user.getUsername())));
    }

    private String nickname(Long userId) {
        User user = userMapper.selectById(userId);
        return nickname(user == null ? null : user.getUsername());
    }

    /** 展示昵称脱敏：首尾字符保留，中间固定三个星号。 */
    private String nickname(String username) {
        if (username == null || username.length() <= 2) return "用户***";
        return username.charAt(0) + "***" + username.charAt(username.length() - 1);
    }

    private ReviewView toView(ProductReview review, String nickname, Long viewerId) {
        boolean anonymous = review.getAnonymous() != null && review.getAnonymous() == 1;
        return new ReviewView(review.getId(), review.getOrderId(), review.getProductId(), review.getRating(),
                review.getContent(), anonymous ? "匿名用户" : nickname, anonymous,
                viewerId != null && viewerId.equals(review.getUserId()),
                review.getStatus(), review.getHideReason(), review.getReplyContent(), review.getReplyAt(),
                review.getAppendContent(), review.getAppendAt(), review.getCreatedAt());
    }

    private PageResult<ReviewView> resultOf(Page<ProductReview> query, Map<Long, String> names, Long viewerId) {
        Page<ReviewView> page = new Page<>(query.getCurrent(), query.getSize(), query.getTotal());
        page.setRecords(query.getRecords().stream()
                .map(review -> toView(review, names.get(review.getUserId()), viewerId)).toList());
        return PageResult.of(page);
    }
}

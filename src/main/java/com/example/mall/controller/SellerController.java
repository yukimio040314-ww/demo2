package com.example.mall.controller;

import com.example.mall.common.PageResult;
import com.example.mall.common.Result;
import com.example.mall.dto.CouponRequests;
import com.example.mall.entity.TradeOrder;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.CouponService;
import com.example.mall.service.ReviewService;
import com.example.mall.service.SellerService;
import com.example.mall.vo.CouponVo;
import com.example.mall.vo.LogisticsView;
import com.example.mall.vo.ReviewView;
import com.example.mall.vo.SellerDashboard;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/seller")
@RequireRole("SELLER")
public class SellerController {
    private final SellerService service;
    private final CouponService couponService;
    private final ReviewService reviewService;
    public SellerController(SellerService service, CouponService couponService, ReviewService reviewService) { this.service = service; this.couponService = couponService; this.reviewService = reviewService; }
    @GetMapping("/dashboard") public Result<SellerDashboard> dashboard() { return Result.success(service.dashboard(UserContext.userId())); }
    @GetMapping("/orders") public Result<PageResult<TradeOrder>> orders(@RequestParam(defaultValue = "1") int page,
                                                                      @RequestParam(defaultValue = "10") int size,
                                                                      @RequestParam(required = false) String status) {
        return Result.success(service.orders(UserContext.userId(), page, size, status));
    }
    /** 发货：承运商与运单号可省略，省略时由服务端生成演示单号；返回单号供前端立即展示。 */
    @PostMapping("/orders/{id}/ship") public Result<LogisticsView> ship(@PathVariable Long id,
                                                                   @RequestParam(required = false) String carrier,
                                                                   @RequestParam(required = false) String trackingNo) {
        return Result.success(service.ship(UserContext.userId(), id, carrier, trackingNo));
    }
    /** 本店评价（含已隐藏），回复入口在同路径 /api/reviews/{id}/reply。 */
    @GetMapping("/reviews") public Result<PageResult<ReviewView>> reviews(@RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int size) { return Result.success(reviewService.sellerPage(UserContext.userId(), page, size)); }
    /** 待回复数量：工作台「评价」页签角标，只统计可见且未回复的评价。 */
    @GetMapping("/reviews/pending-reply") public Result<Long> pendingReply() { return Result.success(reviewService.sellerPendingReply(UserContext.userId())); }
    @GetMapping("/coupons") public Result<List<CouponVo>> coupons() { return Result.success(couponService.sellerCoupons(UserContext.userId())); }
    @PostMapping("/coupons") public Result<CouponVo> createCoupon(@Valid @RequestBody CouponRequests.Save request) { return Result.success(couponService.create(UserContext.userId(), request)); }
    @PutMapping("/coupons/{id}/status") public Result<Void> couponStatus(@PathVariable Long id, @RequestParam int value) { couponService.changeStatus(UserContext.userId(), id, value); return Result.success(); }
    /** 删除券：无人领取走物理删除，已有人领取走软删除隐藏，返回 DELETED / HIDDEN 供前端提示 */
    @DeleteMapping("/coupons/{id}") public Result<java.util.Map<String, String>> deleteCoupon(@PathVariable Long id) { return Result.success(java.util.Map.of("mode", couponService.delete(UserContext.userId(), id))); }
}
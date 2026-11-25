package com.example.mall.controller;

import com.example.mall.common.Result;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.CouponService;
import com.example.mall.vo.CouponVo;
import com.example.mall.vo.UserCouponView;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 买家侧优惠券：领券中心、领取、我的券。 */
@RestController
@RequestMapping("/api/coupons")
@RequireRole({"BUYER", "SELLER", "ADMIN"})
public class CouponController {
    private final CouponService couponService;

    public CouponController(CouponService couponService) {
        this.couponService = couponService;
    }

    @GetMapping
    public Result<List<CouponVo>> onSale() {
        return Result.success(couponService.onSale(UserContext.userId()));
    }

    @PostMapping("/{id}/claim")
    public Result<CouponVo> claim(@PathVariable Long id) {
        return Result.success(couponService.claim(UserContext.userId(), id));
    }

    @GetMapping("/mine")
    public Result<List<UserCouponView>> mine(@RequestParam(required = false) String status) {
        return Result.success(couponService.mine(UserContext.userId(), status));
    }
}

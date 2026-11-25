package com.example.mall.controller;

import com.example.mall.common.PageResult;
import com.example.mall.common.Result;
import com.example.mall.dto.InterestRequests;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.FavoriteService;
import com.example.mall.vo.InterestViews;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/**
 * 商品收藏：收藏、取消、分页查看与单商品状态查询。
 *
 * <p>全部接口只操作当前登录用户自己的数据，归属由 key 里的 userId 决定，不接受前端传入用户标识。</p>
 */
@RestController
@RequestMapping("/api/favorites")
@RequireRole({"BUYER", "SELLER", "ADMIN"})
public class FavoriteController {
    private final FavoriteService favoriteService;

    public FavoriteController(FavoriteService favoriteService) {
        this.favoriteService = favoriteService;
    }

    @GetMapping
    public Result<PageResult<InterestViews.Favorite>> page(@RequestParam(defaultValue = "1") int page,
                                                           @RequestParam(defaultValue = "20") int size) {
        return Result.success(favoriteService.page(UserContext.userId(), page, size));
    }

    /** 重复收藏幂等，返回收藏后的总数供前端更新角标。 */
    @PostMapping
    public Result<Long> add(@Valid @RequestBody InterestRequests.FavoriteAdd request) {
        Long userId = UserContext.userId();
        favoriteService.add(userId, request.productId());
        return Result.success(favoriteService.count(userId));
    }

    @DeleteMapping("/{productId}")
    public Result<Long> remove(@PathVariable Long productId) {
        Long userId = UserContext.userId();
        favoriteService.remove(userId, productId);
        return Result.success(favoriteService.count(userId));
    }

    @GetMapping("/{productId}/status")
    public Result<Boolean> status(@PathVariable Long productId) {
        return Result.success(favoriteService.exists(UserContext.userId(), productId));
    }

    @GetMapping("/count")
    public Result<Long> count() {
        return Result.success(favoriteService.count(UserContext.userId()));
    }
}

package com.example.mall.controller;

import com.example.mall.common.PageResult;
import com.example.mall.common.Result;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.FootprintService;
import com.example.mall.vo.InterestViews;
import org.springframework.web.bind.annotation.*;

/**
 * 浏览足迹与个性化授权：查看、删除单条、清空、开关个性化推荐。
 *
 * <p>关闭个性化后推荐退回热门榜，不再读取足迹；清空足迹时同步删除原始 VIEW 行为。</p>
 */
@RestController
@RequestMapping("/api/footprints")
@RequireRole({"BUYER", "SELLER", "ADMIN"})
public class FootprintController {
    private final FootprintService footprintService;

    public FootprintController(FootprintService footprintService) {
        this.footprintService = footprintService;
    }

    @GetMapping
    public Result<PageResult<InterestViews.Footprint>> page(@RequestParam(defaultValue = "1") int page,
                                                            @RequestParam(defaultValue = "20") int size) {
        return Result.success(footprintService.page(UserContext.userId(), page, size));
    }

    @DeleteMapping("/{productId}")
    public Result<Void> remove(@PathVariable Long productId) {
        footprintService.remove(UserContext.userId(), productId);
        return Result.success();
    }

    @DeleteMapping
    public Result<Void> clear() {
        footprintService.clear(UserContext.userId());
        return Result.success();
    }

    @GetMapping("/personalization")
    public Result<Boolean> personalization() {
        return Result.success(footprintService.personalizationEnabled(UserContext.userId()));
    }

    @PutMapping("/personalization")
    public Result<Boolean> updatePersonalization(@RequestParam boolean enabled) {
        footprintService.setPersonalization(UserContext.userId(), enabled);
        return Result.success(enabled);
    }
}

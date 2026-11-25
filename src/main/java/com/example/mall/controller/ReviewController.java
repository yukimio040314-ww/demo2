package com.example.mall.controller;

import com.example.mall.common.Result;
import com.example.mall.dto.ReviewRequests;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.ReviewService;
import com.example.mall.vo.ReviewView;
import com.example.mall.vo.ReviewViews;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/**
 * 评价：买家提交首评与追评、查看待评价明细；商家回复只允许本店商品的评价。
 *
 * <p>写操作都在 Service 层做归属校验，这里只负责取当前登录用户。</p>
 */
@RestController
@RequestMapping("/api/reviews")
@RequireRole({"BUYER", "SELLER", "ADMIN"})
public class ReviewController {
    private final ReviewService reviewService;

    public ReviewController(ReviewService reviewService) {
        this.reviewService = reviewService;
    }

    @PostMapping
    public Result<ReviewView> submit(@Valid @RequestBody ReviewRequests.Save request) {
        return Result.success(reviewService.submit(UserContext.userId(), request));
    }

    @GetMapping("/mine")
    public Result<ReviewViews.Mine> mine() {
        return Result.success(reviewService.mine(UserContext.userId()));
    }

    @PostMapping("/{id}/append")
    public Result<Void> append(@PathVariable Long id, @Valid @RequestBody ReviewRequests.Append request) {
        reviewService.append(UserContext.userId(), id, request.content());
        return Result.success();
    }

    @PostMapping("/{id}/reply")
    @RequireRole("SELLER")
    public Result<Void> reply(@PathVariable Long id, @Valid @RequestBody ReviewRequests.Reply request) {
        reviewService.reply(UserContext.userId(), id, request.content());
        return Result.success();
    }
}

package com.example.mall.controller;

import com.example.mall.common.Result;
import com.example.mall.dto.ShopRequests;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.ShopService;
import com.example.mall.vo.ShopApplyView;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/shop")
@RequireRole({"BUYER", "SELLER", "ADMIN"})
public class ShopController {
    private final ShopService shopService;

    public ShopController(ShopService shopService) {
        this.shopService = shopService;
    }

    /** 申请开店：普通买家可提交，被拒后再次提交会复用原记录。 */
    @PostMapping("/apply")
    public Result<ShopApplyView> apply(@Valid @RequestBody ShopRequests.Apply request) {
        return Result.success(shopService.apply(UserContext.userId(), request));
    }

    /** 我的店铺状态；shop 为 null 表示还没提交过。 */
    @GetMapping("/mine")
    public Result<ShopApplyView> mine() {
        return Result.success(shopService.mine(UserContext.userId()));
    }
}

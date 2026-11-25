package com.example.mall.controller;

import com.example.mall.common.Result;
import com.example.mall.dto.TradeRequests;
import com.example.mall.entity.AfterSale;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.AfterSaleService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/after-sales")
public class AfterSaleController {
    private final AfterSaleService afterSaleService;
    public AfterSaleController(AfterSaleService afterSaleService) { this.afterSaleService = afterSaleService; }
    @PostMapping @RequireRole({"BUYER", "SELLER", "ADMIN"}) public Result<AfterSale> apply(@Valid @RequestBody TradeRequests.AfterSaleCreate request) { return Result.success(afterSaleService.apply(UserContext.userId(), request)); }
    @GetMapping @RequireRole({"BUYER", "SELLER", "ADMIN"}) public Result<List<AfterSale>> list() { return Result.success(afterSaleService.list(UserContext.userId())); }
    @GetMapping("/review") @RequireRole({"SELLER", "ADMIN"}) public Result<List<AfterSale>> reviewList() { return Result.success(afterSaleService.reviewList(UserContext.userId(), UserContext.get().role())); }
    @PostMapping("/{id}/audit") @RequireRole({"SELLER", "ADMIN"}) public Result<Void> audit(@PathVariable Long id, @RequestParam boolean approved, @RequestParam(required = false, defaultValue = "") String remark) { afterSaleService.audit(UserContext.userId(), UserContext.get().role(), id, approved, remark); return Result.success(); }
}

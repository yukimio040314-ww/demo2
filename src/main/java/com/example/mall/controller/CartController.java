package com.example.mall.controller;

import com.example.mall.common.Result;
import com.example.mall.dto.TradeRequests;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.CartService;
import com.example.mall.vo.CartItemView;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/cart")
@RequireRole({"BUYER", "SELLER", "ADMIN"})
public class CartController {
    private final CartService cartService;
    public CartController(CartService cartService) { this.cartService = cartService; }
    @GetMapping public Result<List<CartItemView>> list() { return Result.success(cartService.list(UserContext.userId())); }
    @PostMapping public Result<CartItemView> save(@Valid @RequestBody TradeRequests.CartSave request) { return Result.success(cartService.save(UserContext.userId(), request)); }
    @PutMapping("/{id}") public Result<CartItemView> update(@PathVariable Long id, @Valid @RequestBody TradeRequests.CartUpdate request) { return Result.success(cartService.updateQuantity(UserContext.userId(), id, request)); }
    @PutMapping("/{id}/selected") public Result<Void> selected(@PathVariable Long id, @RequestParam boolean value) { cartService.select(UserContext.userId(), id, value); return Result.success(); }
    @DeleteMapping("/{id}") public Result<Void> delete(@PathVariable Long id) { cartService.delete(UserContext.userId(), id); return Result.success(); }
}
package com.example.mall.controller;

import com.example.mall.common.Result;
import com.example.mall.dto.AddressRequests;
import com.example.mall.dto.ProfileRequests;
import com.example.mall.entity.UserAddress;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.PointsService;
import com.example.mall.service.UserService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/users")
@RequireRole({"BUYER", "SELLER", "ADMIN"})
public class UserController {
    private final UserService userService;
    private final PointsService pointsService;
    public UserController(UserService userService, PointsService pointsService) { this.userService = userService; this.pointsService = pointsService; }
    @GetMapping("/me") public Result<com.example.mall.vo.UserView> me() { return Result.success(userService.view(UserContext.userId())); }
    @PutMapping("/me") public Result<com.example.mall.vo.UserView> update(@Valid @RequestBody ProfileRequests.Update request) { return Result.success(userService.updateProfile(UserContext.userId(), request)); }
    /** 我的积分：余额、累计获得与最近明细。 */
    @GetMapping("/me/points") public Result<PointsService.Summary> points() { return Result.success(pointsService.of(UserContext.userId())); }
    @GetMapping("/addresses") public Result<List<UserAddress>> addresses() { return Result.success(userService.addresses(UserContext.userId())); }
    @PostMapping("/addresses") public Result<UserAddress> saveAddress(@RequestParam(required = false) Long id, @Valid @RequestBody AddressRequests.Save request) { return Result.success(userService.saveAddress(UserContext.userId(), id, request)); }
    @DeleteMapping("/addresses/{id}") public Result<Void> deleteAddress(@PathVariable Long id) { userService.deleteAddress(UserContext.userId(), id); return Result.success(); }
}

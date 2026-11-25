package com.example.mall.controller;

import com.example.mall.common.Result;
import com.example.mall.dto.AuthRequests;
import com.example.mall.security.RequireRole;
import com.example.mall.security.TokenBlacklistService;
import com.example.mall.security.UserContext;
import com.example.mall.service.UserService;
import com.example.mall.vo.AuthResult;
import com.example.mall.vo.UserView;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpHeaders;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final UserService userService;
    private final TokenBlacklistService tokenBlacklistService;
    public AuthController(UserService userService, TokenBlacklistService tokenBlacklistService) { this.userService = userService; this.tokenBlacklistService = tokenBlacklistService; }
    @PostMapping("/register") public Result<AuthResult> register(@Valid @RequestBody AuthRequests.Register request) { return Result.success(userService.register(request)); }
    @PostMapping("/login") public Result<AuthResult> login(@Valid @RequestBody AuthRequests.Login request) { return Result.success(userService.login(request)); }
    @GetMapping("/me") @RequireRole({"BUYER", "SELLER", "ADMIN"}) public Result<UserView> me() { return Result.success(userService.view(UserContext.userId())); }
    @PostMapping("/logout") @RequireRole({"BUYER", "SELLER", "ADMIN"}) public Result<Void> logout(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) { tokenBlacklistService.revoke(authorization.substring(7)); return Result.success(); }
}

package com.example.mall.controller;

import com.example.mall.common.BusinessException;
import com.example.mall.common.Result;
import com.example.mall.dto.PaymentRequests;
import com.example.mall.security.RequireRole;
import com.example.mall.security.UserContext;
import com.example.mall.service.PaymentService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {
    private final PaymentService paymentService;
    public PaymentController(PaymentService paymentService) { this.paymentService = paymentService; }
    @PostMapping("/{orderNo}/mock") @RequireRole({"BUYER", "SELLER", "ADMIN"}) public Result<Map<String, String>> mockPay(@PathVariable String orderNo) { paymentService.mockPay(UserContext.userId(), orderNo); return Result.success(Map.of("status", "PAID")); }
    @PostMapping("/callback") public Result<Void> callback(@Valid @RequestBody PaymentRequests.Callback request, @RequestHeader(value = "X-Payment-Signature", required = false) String signature) { paymentService.callback(request, signature); return Result.success(); }
}

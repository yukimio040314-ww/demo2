package com.example.mall.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public final class PaymentRequests {
    private PaymentRequests() { }
    /**
     * 支付回调请求。timestamp 为秒级 epoch，nonce 为随机串，二者参与签名并用于防重放；
     * 签名原文规范见 mall.payment 的接口文档与 PaymentService#canonicalPayload。
     */
    public record Callback(@NotBlank String orderNo, @NotBlank String paymentNo,
                           @NotNull @DecimalMin("0.01") BigDecimal amount,
                           @NotBlank String status,
                           @NotNull Long timestamp,
                           @NotBlank @Size(max = 64) String nonce) { }
}

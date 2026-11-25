package com.example.mall.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class TradeRequests {
    private TradeRequests() { }
    public record CartSave(@NotNull Long productId, @NotNull @Min(1) Integer quantity) { }
    public record CartUpdate(@NotNull @Min(1) Integer quantity) { }
    public record OrderCreate(@NotBlank @Size(max = 64) String requestNo, @NotNull Long addressId, @NotNull Long productId, @NotNull @Min(1) Integer quantity, String remark, Long userCouponId) { }
    public record CartOrderCreate(@NotBlank @Size(max = 64) String requestNo, @NotNull Long addressId, String remark, Long userCouponId) { }
    public record AfterSaleCreate(@NotNull Long orderId, @NotBlank @Pattern(regexp = "REFUND|RETURN|EXCHANGE", message = "售后类型无效") String type, @NotBlank @Size(max = 255) String reason) { }
}

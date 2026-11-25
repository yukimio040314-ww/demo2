package com.example.mall.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public final class CouponRequests {
    private CouponRequests() {
    }

    /** 商家发券：首期只做店铺满减券，优惠额不得超过门槛。 */
    public record Save(@NotBlank @Size(max = 64) String name,
                        @NotNull @DecimalMin("0.01") BigDecimal thresholdAmount,
                        @NotNull @DecimalMin("0.01") BigDecimal discountAmount,
                        @NotNull @Min(1) @Max(100000) Integer totalQuantity,
                        @NotNull @Min(1) @Max(10) Integer perUserLimit,
                        @NotNull LocalDateTime startAt,
                        @NotNull LocalDateTime endAt) {
    }
}

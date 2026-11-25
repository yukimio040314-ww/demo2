package com.example.mall.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 评价相关入参：首评、追评、商家回复、治理状态变更。 */
public final class ReviewRequests {
    private ReviewRequests() {
    }

    public record Save(@NotNull Long orderItemId,
                       @NotNull @Min(1) @Max(5) Integer rating,
                       @NotBlank @Size(max = 500) String content,
                       Boolean anonymous) {
    }

    public record Append(@NotBlank @Size(max = 500) String content) {
    }

    public record Reply(@NotBlank @Size(max = 500) String content) {
    }

    /** 治理：0=隐藏 1=恢复；隐藏必须给出原因，低评分不构成理由。 */
    public record Status(@NotNull @Min(0) @Max(1) Integer value, @Size(max = 200) String reason) {
    }
}

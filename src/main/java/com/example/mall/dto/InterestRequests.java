package com.example.mall.dto;

import jakarta.validation.constraints.NotNull;

public final class InterestRequests {
    private InterestRequests() { }

    public record FavoriteAdd(@NotNull(message = "商品不能为空") Long productId) { }
}

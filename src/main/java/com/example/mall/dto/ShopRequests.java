package com.example.mall.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class ShopRequests {
    private ShopRequests() { }

    public record Apply(@NotBlank @Size(max = 64) String name, @Size(max = 255) String description) { }
}

package com.example.mall.dto;

import jakarta.validation.constraints.NotBlank;

public final class AddressRequests {
    private AddressRequests() { }
    public record Save(@NotBlank String receiver, @NotBlank String phone, @NotBlank String province, @NotBlank String city, @NotBlank String district, @NotBlank String detail, Boolean defaultAddress) { }
}

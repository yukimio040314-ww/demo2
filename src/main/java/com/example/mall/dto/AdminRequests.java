package com.example.mall.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public final class AdminRequests {
    private AdminRequests() { }
    public record RoleUpdate(@NotBlank @Pattern(regexp = "BUYER|SELLER|ADMIN") String role) { }
}
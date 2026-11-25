package com.example.mall.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class ProfileRequests {
    private ProfileRequests() { }
    public record Update(@NotBlank @Size(max = 64) String nickname, @Pattern(regexp = "^$|^1[3-9]\\d{9}$", message = "手机号格式不正确") String phone, @Email(message = "邮箱格式不正确") String email) { }
}

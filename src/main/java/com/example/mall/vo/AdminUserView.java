package com.example.mall.vo;

public record AdminUserView(Long id, String username, String nickname, String role, String phone, String email, Integer status) { }
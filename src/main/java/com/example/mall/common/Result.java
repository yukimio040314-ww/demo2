package com.example.mall.common;

import lombok.Getter;

@Getter
public class Result<T> {
    private final int code;
    private final String message;
    private final T data;
    private Result(int code, String message, T data) { this.code = code; this.message = message; this.data = data; }
    public static <T> Result<T> success(T data) { return new Result<>(0, "success", data); }
    public static <T> Result<T> success() { return success(null); }
    public static <T> Result<T> failure(int code, String message) { return new Result<>(code, message, null); }
}

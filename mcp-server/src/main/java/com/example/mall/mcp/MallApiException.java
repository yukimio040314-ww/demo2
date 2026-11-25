package com.example.mall.mcp;

/** 转发失败时抛出的可读异常：消息会直接作为 tool result 返回给模型。 */
public class MallApiException extends RuntimeException {
    public MallApiException(String message) {
        super(message);
    }
}

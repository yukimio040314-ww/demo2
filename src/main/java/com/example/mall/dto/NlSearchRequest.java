package com.example.mall.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 自然语言搜索请求。
 * <p>query 上限 200 字符：超长文本既无解析价值，也会放大模型调用成本。</p>
 */
public record NlSearchRequest(@NotBlank @Size(max = 200) String query, Long page, Long size) {
}

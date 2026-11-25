package com.example.mall.vo;

import com.example.mall.common.PageResult;
import com.example.mall.entity.Product;

import java.math.BigDecimal;
import java.util.List;

/**
 * 自然语言搜索结果。
 *
 * @param resolved 解析出的结构化条件，供前端回填筛选项
 * @param chips    可逐项删除的条件标签，删除后前端改走普通分页接口
 * @param source   解析来源：LLM（模型补全）/ RULE（规则命中）/ FALLBACK（降级为普通关键词）
 * @param result   与普通分页接口一致的结果结构
 */
public record NlSearchResponse(Resolved resolved, List<Chip> chips, String source, PageResult<Product> result) {

    public record Resolved(String keyword, Long categoryId, String brand, BigDecimal minPrice, BigDecimal maxPrice, String sort) {
    }

    public record Chip(String field, String label, Object value) {
    }
}

package com.example.mall.vo;

import java.time.LocalDate;

/**
 * 引用条目：只在命中知识库时返回，前端据此渲染“依据”区域。
 *
 * @param snippet 正文摘要，已截断，用于卡片预览
 */
public record KnowledgeCitation(Long articleId, String title, String snippet, double score, LocalDate updatedAt) {
}

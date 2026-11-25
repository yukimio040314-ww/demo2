package com.example.mall.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 知识条目的新增与编辑共用一套字段。 */
public final class KnowledgeRequests {
    private KnowledgeRequests() {
    }

    public record Save(
            @NotBlank(message = "标题不能为空") @Size(max = 120, message = "标题不能超过 120 字") String title,
            @Size(max = 32, message = "分类不能超过 32 字") String category,
            @NotBlank(message = "正文不能为空") String content,
            @Size(max = 255, message = "关键词不能超过 255 字") String keywords,
            Integer priority) {
    }
}

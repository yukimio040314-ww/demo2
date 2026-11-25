package com.example.mall.controller;

import com.example.mall.common.PageResult;
import com.example.mall.common.Result;
import com.example.mall.entity.KnowledgeArticle;
import com.example.mall.security.RequireRole;
import com.example.mall.service.KnowledgeService;
import org.springframework.web.bind.annotation.*;

/**
 * 平台规则查询：只暴露已发布条目，供聊天引用卡片展开与管理端以外的展示使用。
 */
@RestController
@RequestMapping("/api/knowledge")
@RequireRole({"BUYER", "SELLER", "ADMIN"})
public class KnowledgeController {
    private final KnowledgeService knowledgeService;

    public KnowledgeController(KnowledgeService knowledgeService) {
        this.knowledgeService = knowledgeService;
    }

    @GetMapping("/articles")
    public Result<PageResult<KnowledgeArticle>> page(@RequestParam(required = false) String keyword,
                                                     @RequestParam(defaultValue = "1") int page,
                                                     @RequestParam(defaultValue = "10") int size) {
        return Result.success(knowledgeService.page(keyword, page, size, false));
    }

    @GetMapping("/articles/{id}")
    public Result<KnowledgeArticle> detail(@PathVariable Long id) {
        KnowledgeArticle article = knowledgeService.detail(id);
        if (article.getStatus() == null || article.getStatus() != 1) {
            throw new com.example.mall.common.BusinessException(404, "知识条目不存在");
        }
        return Result.success(article);
    }
}

package com.example.mall.service;

import java.util.Map;
import java.util.Set;

/**
 * 自然语言解析可用的"站内词典"快照，取自数据库，用于把口语词映射到真实类目/品牌。
 *
 * @param categoryTokens 口语词（含类目名本身）→ 类目 ID
 * @param categoryNames  类目 ID → 类目名，用于生成条件标签
 * @param leafCategoryIds 叶子类目集合，父类目不可作为最终筛选条件
 * @param brands         在售商品品牌集合（大写）
 */
public record NlCatalog(Map<String, Long> categoryTokens, Map<Long, String> categoryNames,
                        Set<Long> leafCategoryIds, Set<String> brands) {

    public static NlCatalog empty() {
        return new NlCatalog(Map.of(), Map.of(), Set.of(), Set.of());
    }
}

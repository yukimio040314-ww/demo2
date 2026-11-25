package com.example.mall.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.util.List;

/**
 * 商品对比结果：按参数名横向对齐，缺失与不可比都显式表达，便于前端与 Agent 引用。
 *
 * <p>全局 Jackson 配置为 non_null，但对比结果需要稳定的字段结构（unit / value 为 null 时
 * 前端要能直接取值而不是先判 key 是否存在），因此这里显式覆盖为 ALWAYS。</p>
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ProductCompareView(List<ProductBrief> products, List<SpecRow> specs) {

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record ProductBrief(Long id, String name, String brand, BigDecimal price, Integer stock) { }

    /**
     * @param diff           该行在不同商品间是否存在差异
     * @param bestProductIds 按 compare_direction 判定的最优项；方向为 NONE 或无法比较时返回空列表
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record SpecRow(String key, String unit, String direction, boolean diff,
                          List<Long> bestProductIds, List<SpecCell> values) { }

    /** missing=true 表示该商品未维护此项参数，前端应显示"暂无数据"而不是留空。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record SpecCell(Long productId, String value, boolean missing) { }
}

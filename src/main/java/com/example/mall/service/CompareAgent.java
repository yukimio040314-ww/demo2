package com.example.mall.service;

import com.example.mall.entity.Product;
import com.example.mall.vo.ProductCompareView;
import dev.langchain4j.model.chat.ChatLanguageModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 比较决策 Agent：在候选里选一个"最值得先看"的，并把取舍讲清楚。
 *
 * <p>排序来自检索 Agent 的评分，这一层不重新造分数，只做两件事：把结构化参数摊平（谁强在哪），
 * 以及用模型把结论写成可读的推荐理由。模型输出必须通过事实校验，失败就退回模板——模板同样
 * 引用真实价格与评分，所以降级不会变成"没有理由"。</p>
 */
@Service
public class CompareAgent {
    private static final Logger log = LoggerFactory.getLogger(CompareAgent.class);
    private static final int COMPARE_LIMIT = 3;
    /** 规则回复里最多列几条规格差异，再多会盖掉价格与评价这两条主因。 */
    private static final int SPEC_LINES = 2;

    private final ProductSpecService specService;

    public CompareAgent(ProductSpecService specService) {
        this.specService = specService;
    }

    public record Decision(SearchAgent.Candidate best, List<SearchAgent.Candidate> ranking, String specTable,
                           String narrative, String tradeoff, boolean modelUsed, boolean modelRejected) { }

    public Decision decide(String message, RequirementAgent.Requirement requirement,
                           List<SearchAgent.Candidate> candidates, ChatLanguageModel model,
                           String promptTemplate, AnswerFactGuard guard) {
        List<SearchAgent.Candidate> ranking = candidates.stream().limit(COMPARE_LIMIT).toList();
        SearchAgent.Candidate best = ranking.get(0);
        ProductCompareView view = specView(ranking);
        String specTable = view == null ? "" : specService.describe(view);
        if (specTable == null) specTable = "";
        String facts = facts(ranking, specTable);
        boolean rejected = false;
        if (model != null && promptTemplate != null && !promptTemplate.isBlank()) {
            try {
                String prompt = promptTemplate
                        .replace("{{REQUIREMENT}}", requirementText(requirement))
                        .replace("{{CANDIDATES}}", facts)
                        .replace("{{SPECS}}", specTable.isBlank() ? "暂无结构化参数" : specTable);
                String generated = model.generate(prompt);
                if (generated != null && !generated.isBlank()
                        && guard.check(generated, facts, message).isEmpty()) {
                    return new Decision(best, ranking, specTable, generated.trim(),
                            tradeoff(ranking), true, false);
                }
                // 模型给了答案但没过校验：这是"答错率"的真实信号，按 WARN 留痕并回传前端
                log.warn("比较 Agent 输出未通过事实校验，改用模板: {}", generated);
                rejected = true;
            } catch (Exception exception) {
                log.warn("比较 Agent 模型调用失败，改用模板: {}", exception.getMessage());
            }
        }
        return new Decision(best, ranking, specTable, template(requirement, ranking, specDiff(best, ranking, view)),
                tradeoff(ranking), false, rejected);
    }

    /** 规则模板：预算贴合 + 评价 + 规格差异 + 与次选的价差，全部来自候选快照。 */
    private String template(RequirementAgent.Requirement requirement, List<SearchAgent.Candidate> ranking,
                            SpecDiff spec) {
        SearchAgent.Candidate best = ranking.get(0);
        StringBuilder text = new StringBuilder("我建议优先看「").append(best.name())
                .append("」（¥").append(money(best.price())).append("，").append(best.reason()).append("）。");
        List<String> reasons = new ArrayList<>();
        // 只说用户真的给过的条件：没给预算就不能说"在你给的范围内"
        if (requirement.budgetMax() != null) {
            reasons.add("¥" + money(best.price()) + " 没有超过预算 ¥" + money(requirement.budgetMax()));
        } else if (requirement.budgetMin() != null) {
            reasons.add("¥" + money(best.price()) + " 在你给的 ¥" + money(requirement.budgetMin()) + " 以上");
        } else if (ranking.size() > 1) {
            reasons.add("在 " + ranking.size() + " 款候选里综合排序第一");
        } else {
            reasons.add("同类里当前只有这一款符合条件");
        }
        if (best.reviewCount() > 0) reasons.add("已有 " + best.reviewCount() + " 条评价、平均 "
                + best.rating().setScale(1, RoundingMode.HALF_UP) + " 分");
        // 只列这款商品描述里真实出现的偏好词，不能把用户说的所有偏好都算成"对得上"
        List<String> matched = matchedPreferences(best, requirement.preferences());
        if (!matched.isEmpty()) {
            reasons.add("描述里能对上「" + String.join("、", matched) + "」");
        }
        text.append("理由是：").append(String.join("；", reasons)).append("。");
        if (!spec.text().isBlank()) {
            text.append("规格上：").append(spec.text()).append("。");
            // 推荐款参数不占优时必须说清排序依据，否则"推荐 A、规格写 B 更好"看着自相矛盾
            if (!spec.bestHasEdge()) {
                text.append("它的参数并不是每项最强，推荐主要看销量与评价；更在意参数可以按上面的对照换选。");
            }
        } else if (ranking.size() > 1) {
            text.append("候选商品暂无可对比的结构化参数，上面只比了价格与评价。");
        }
        if (ranking.size() > 1) {
            SearchAgent.Candidate second = ranking.get(1);
            BigDecimal gap = best.price().subtract(second.price());
            // 只陈述价差方向，不暗示"贵的就是配置更高"——参数强弱要看上面的规格对照
            text.append(gap.signum() >= 0 ? "想省钱可以看" : "也可以看")
                    .append("「").append(second.name()).append("」（¥").append(money(second.price())).append("）");
            if (gap.signum() == 0) text.append("，与它同价。");
            else text.append("，").append(gap.signum() > 0 ? "便宜 ¥" : "贵 ¥")
                    .append(money(gap.abs())).append("。");
        }
        return text.toString();
    }


    /** 偏好词与商品文本的交集，顺序跟用户表述一致；用于避免"全命中"的假陈述。 */
    private List<String> matchedPreferences(SearchAgent.Candidate candidate, List<String> preferences) {
        if (preferences == null || preferences.isEmpty()) return List.of();
        Product product = candidate.product();
        String text = (product.getName() == null ? "" : product.getName())
                + (product.getDescription() == null ? "" : product.getDescription())
                + (product.getBrand() == null ? "" : product.getBrand());
        return preferences.stream().filter(text::contains).toList();
    }

    /** 取舍：只陈述可核对的事实（价差、评分差、库存），不做主观夸大。 */
    private String tradeoff(List<SearchAgent.Candidate> ranking) {
        if (ranking.size() < 2) return "同类里目前只有这一款符合条件，没有可对比的次选。";
        SearchAgent.Candidate best = ranking.get(0);
        SearchAgent.Candidate second = ranking.get(1);
        BigDecimal gap = second.price().subtract(best.price());
        String direction = gap.signum() > 0 ? "贵" : gap.signum() < 0 ? "便宜" : "同价";
        StringBuilder text = new StringBuilder("「").append(second.name()).append("」比「").append(best.name())
                .append("」");
        if (gap.signum() == 0) {
            text.append("价格相同");
        } else {
            text.append(direction).append(" ¥").append(money(gap.abs()));
        }
        if (second.reviewCount() == 0) {
            text.append("，但暂无评价");
        } else if (best.reviewCount() == 0) {
            text.append("，而它已有 ").append(second.reviewCount()).append(" 条评价");
        } else {
            BigDecimal ratingGap = second.rating().subtract(best.rating());
            if (ratingGap.abs().compareTo(new BigDecimal("0.1")) >= 0) {
                text.append("，评分").append(ratingGap.signum() > 0 ? "高 " : "低 ")
                        .append(ratingGap.abs().setScale(1, RoundingMode.HALF_UP)).append(" 分");
            }
        }
        // 只说事实差异，不替用户定取舍：次选可能更贵，"想省钱选次选"就成了错话
        return text.append("；两款都在当前筛选内，取舍看预算与口碑这两条差异。").toString();
    }

    /** 结构化参数；不足 2 款或读取失败时返回 null，调用方按"无规格数据"处理。 */
    private ProductCompareView specView(List<SearchAgent.Candidate> ranking) {
        if (ranking.size() < 2) return null;
        String ids = ranking.stream().map(candidate -> String.valueOf(candidate.id()))
                .collect(Collectors.joining(","));
        try {
            return specService.compare(ids);
        } catch (RuntimeException exception) {
            log.info("结构化参数暂不可用: {}", exception.getMessage());
            return null;
        }
    }

    /**
     * 规则路径的规格差异：只陈述"哪一项谁更优、另一方是多少"，不改写检索排序。
     * 模型关闭时靠它保证"按规格比较"仍然成立；没有规格数据时返回空串，回复里不出现半句残话。
     */
    private SpecDiff specDiff(SearchAgent.Candidate best, List<SearchAgent.Candidate> ranking,
                              ProductCompareView view) {
        if (view == null) return new SpecDiff("", true);
        List<String> parts = new ArrayList<>();
        boolean bestHasEdge = false;
        for (ProductCompareView.SpecRow row : view.specs()) {
            if (parts.size() >= SPEC_LINES) break;
            if (!row.diff() || row.bestProductIds().isEmpty()) continue;
            // 有候选缺这项参数说明不是同一品类（台灯没有"水箱容量"），跳过避免错位比较
            if (row.values().stream().anyMatch(ProductCompareView.SpecCell::missing)) continue;
            Map<Long, String> values = new LinkedHashMap<>();
            for (ProductCompareView.SpecCell cell : row.values()) {
                if (!cell.missing()) values.put(cell.productId(), cell.value());
            }
            Long winner = row.bestProductIds().get(0);
            String winValue = values.get(winner);
            if (winValue == null) continue;
            String unit = row.unit() == null ? "" : row.unit();
            Map.Entry<Long, String> other = values.entrySet().stream()
                    .filter(entry -> !row.bestProductIds().contains(entry.getKey()))
                    .findFirst().orElse(null);
            if (other == null) continue;
            if (row.bestProductIds().contains(best.id())) bestHasEdge = true;
            parts.add("「" + row.key() + "」" + label(best, winner) + " " + winValue + unit
                    + " 更优（" + label(best, other.getKey()) + " " + other.getValue() + unit + "）");
        }
        return new SpecDiff(String.join("；", parts), bestHasEdge);
    }

    /** 不用 A/B 编号，直接写"推荐款/另一款"，用户不必再对编号表。 */
    private String label(SearchAgent.Candidate best, Long productId) {
        return productId.equals(best.id()) ? "推荐款" : "另一款";
    }

    /** @param bestHasEdge 推荐款是否在至少一项差异参数上占优；false 时回复要解释排序依据 */
    private record SpecDiff(String text, boolean bestHasEdge) { }

    private String facts(List<SearchAgent.Candidate> ranking, String specTable) {
        StringBuilder text = new StringBuilder();
        for (SearchAgent.Candidate candidate : ranking) {
            text.append("商品ID=").append(candidate.id())
                    .append("，名称=").append(candidate.name())
                    .append("，价格=¥").append(money(candidate.price()))
                    .append("，库存=").append(candidate.product().getStock())
                    .append("，评分=").append(candidate.reviewCount() == 0 ? "暂无评价"
                            : candidate.rating().setScale(1, RoundingMode.HALF_UP) + "（" + candidate.reviewCount() + " 条）")
                    .append("，销量=").append(candidate.product().getSales())
                    .append("\n");
        }
        if (!specTable.isBlank()) text.append(specTable);
        return text.toString();
    }

    private String requirementText(RequirementAgent.Requirement requirement) {
        List<String> parts = new ArrayList<>();
        if (requirement.budgetMax() != null) parts.add("预算不超过 ¥" + money(requirement.budgetMax()));
        if (requirement.scene() != null) parts.add("场景=" + requirement.scene());
        if (requirement.space() != null) parts.add("空间=" + requirement.space());
        if (!requirement.preferences().isEmpty()) parts.add("偏好=" + String.join("、", requirement.preferences()));
        if (requirement.quantity() != null) parts.add("数量=" + requirement.quantity());
        return parts.isEmpty() ? "未提供明确条件" : String.join("；", parts);
    }

    private String money(BigDecimal value) {
        return value == null ? "0" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}

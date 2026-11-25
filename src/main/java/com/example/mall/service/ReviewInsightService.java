package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.common.BusinessException;
import com.example.mall.entity.ProductReview;
import com.example.mall.mapper.ProductMapper;
import com.example.mall.mapper.ProductReviewMapper;
import com.example.mall.vo.ReviewViews;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 评价要点摘要：把可见评价按好评 / 差评分开，聚出被反复提到的要点。
 *
 * <p>这里是<b>规则聚类</b>，不是模型生成：每个要点由固定关键词表命中，统计"提及条数"，
 * 再取一条原文作摘录。好处是同一批评价永远得出同一结论，可写断言、可回溯到原文；
 * 代价是词表外的表述聚不出来（例如用户只说"用着一般"）。词表按当前在售品类维护。</p>
 */
@Service
public class ReviewInsightService {
    /** 只统计最近这么多条，避免评价变多后每次请求扫全表。 */
    private static final int SCAN_LIMIT = 200;
    /** 好评/差评各展示前几个要点。 */
    private static final int TOP_N = 3;
    private static final int QUOTE_LIMIT = 36;

    private static final int POSITIVE_MIN_RATING = 4;
    private static final int NEGATIVE_MAX_RATING = 2;

    /** 要点 → 关键词。顺序即并列时的展示顺序，保证结果稳定。 */
    private static final Map<String, List<String>> TOPICS = new LinkedHashMap<>();

    static {
        TOPICS.put("音质", List.of("音质", "声音", "低频", "高音", "人声", "声场"));
        TOPICS.put("降噪", List.of("降噪", "隔音"));
        TOPICS.put("续航", List.of("续航", "电量", "充电", "掉电"));
        TOPICS.put("佩戴", List.of("佩戴", "夹耳", "耳压", "舒服", "舒适"));
        TOPICS.put("做工", List.of("做工", "手感", "质感", "缝隙", "开孔"));
        TOPICS.put("外观", List.of("外观", "颜值", "好看", "颜色", "配色"));
        TOPICS.put("性价比", List.of("性价比", "划算", "值这个价", "便宜", "贵"));
        TOPICS.put("物流", List.of("物流", "快递", "送货", "到货", "发货"));
        TOPICS.put("包装", List.of("包装", "盒子", "外箱"));
        TOPICS.put("客服售后", List.of("客服", "售后", "退货", "退款", "回复"));
        TOPICS.put("上手", List.of("说明书", "教程", "上手", "设置", "配对"));
        TOPICS.put("尺寸重量", List.of("尺寸", "大小", "重量", "偏重", "偏大", "偏小"));
        TOPICS.put("口感味道", List.of("味道", "口感", "香气", "苦涩", "酸"));
        TOPICS.put("材质", List.of("材质", "面料", "掉色", "起球"));
        TOPICS.put("灯光", List.of("亮度", "色温", "护眼", "频闪", "刺眼"));
        TOPICS.put("性能", List.of("流畅", "卡顿", "发热", "速度", "延迟"));
    }

    private final ProductReviewMapper reviewMapper;
    private final ProductMapper productMapper;

    public ReviewInsightService(ProductReviewMapper reviewMapper, ProductMapper productMapper) {
        this.reviewMapper = reviewMapper;
        this.productMapper = productMapper;
    }

    public ReviewViews.Insight insight(Long productId) {
        if (productMapper.selectById(productId) == null) throw new BusinessException(404, "商品不存在");
        List<ProductReview> reviews = reviewMapper.selectList(new LambdaQueryWrapper<ProductReview>()
                .select(ProductReview::getRating, ProductReview::getContent)
                .eq(ProductReview::getProductId, productId)
                .eq(ProductReview::getStatus, "VISIBLE")
                .orderByDesc(ProductReview::getId)
                .last("LIMIT " + SCAN_LIMIT));
        if (reviews.isEmpty()) return new ReviewViews.Insight("暂无可见评价，完成订单后可以来说两句。", 0, List.of(), List.of());

        Bucket pros = new Bucket();
        Bucket cons = new Bucket();
        int positive = 0;
        int negative = 0;
        for (ProductReview review : reviews) {
            int rating = review.getRating() == null ? 0 : review.getRating();
            Bucket target;
            if (rating >= POSITIVE_MIN_RATING) {
                positive++;
                target = pros;
            } else if (rating <= NEGATIVE_MAX_RATING) {
                negative++;
                target = cons;
            } else {
                // 3 星不参与好评/差评聚类，但计入 analyzed
                continue;
            }
            target.accept(review.getContent());
        }
        return new ReviewViews.Insight(summary(reviews.size(), positive, negative, pros, cons),
                reviews.size(), pros.topN(), cons.topN());
    }

    private String summary(int analyzed, int positive, int negative, Bucket pros, Bucket cons) {
        List<String> proLabels = pros.topN().stream().map(ReviewViews.Topic::label).toList();
        List<String> conLabels = cons.topN().stream().map(ReviewViews.Topic::label).toList();
        StringBuilder text = new StringBuilder("根据最近 ").append(analyzed).append(" 条可见评价（好评 ")
                .append(positive).append(" 条、差评 ").append(negative).append(" 条）：");
        if (proLabels.isEmpty()) {
            text.append("好评暂无集中提及的要点");
        } else {
            text.append("好评集中在").append(quoted(proLabels));
        }
        text.append("；");
        if (conLabels.isEmpty()) {
            text.append("差评暂无集中提及的要点。");
        } else {
            text.append("差评主要提到").append(quoted(conLabels)).append("。");
        }
        return text.toString();
    }

    private String quoted(List<String> labels) {
        return labels.stream().map(label -> "「" + label + "」").reduce((a, b) -> a + b).orElse("");
    }

    /** 一次聚类过程：按要点累计条数，并保留第一条命中的原文。 */
    private static final class Bucket {
        private final Map<String, long[]> counts = new LinkedHashMap<>();
        private final Map<String, String> quotes = new LinkedHashMap<>();

        void accept(String content) {
            if (content == null || content.isBlank()) return;
            for (Map.Entry<String, List<String>> topic : TOPICS.entrySet()) {
                // 一条评价对同一要点只计一次，避免长文本里出现多个关键词被重复计数
                if (!hits(content, topic.getValue())) continue;
                counts.computeIfAbsent(topic.getKey(), key -> new long[1])[0]++;
                quotes.putIfAbsent(topic.getKey(), quote(content));
            }
        }

        List<ReviewViews.Topic> topN() {
            List<Map.Entry<String, long[]>> ranked = new ArrayList<>(counts.entrySet());
            // 条数降序；并列时按词表顺序（LinkedHashMap 的插入顺序）稳定排列
            ranked.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
            return ranked.stream().limit(TOP_N)
                    .map(entry -> new ReviewViews.Topic(entry.getKey(), entry.getValue()[0], quotes.get(entry.getKey())))
                    .toList();
        }

        private static boolean hits(String content, List<String> keywords) {
            for (String keyword : keywords) {
                if (content.contains(keyword)) return true;
            }
            return false;
        }

        private static String quote(String content) {
            String flat = content.replaceAll("\\s+", " ").trim();
            return flat.length() <= QUOTE_LIMIT ? flat : flat.substring(0, QUOTE_LIMIT) + "…";
        }
    }
}
